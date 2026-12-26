package neiro.setup

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.result.LocalResultEventBus
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.extension.model.InstallStep
import eu.kanade.tachiyomi.ui.home.TabEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import logcat.LogPriority
import mihon.core.metro.metroGraph
import neiro.data.db.NeiroDb
import neiro.home.HomeSeries
import neiro.library.HiddenSeries
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.interactor.GetChapter
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.source.local.LocalSource
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * The extension each of the [missing] sources comes from, with those of them it has, in the order of [missing]. Of
 * several with the same source the newest.
 */
internal fun listingsFor(
    missing: List<Long>,
    available: List<Extension.Available>,
): Map<Extension.Available, List<Long>> {
    val byId = missing.associateWith { id ->
        available.filter { extension -> extension.sources.any { it.id == id } }
            .maxWithOrNull(compareBy<Extension.Available> { it.versionCode }.thenBy { it.libVersion })
    }
    return buildMap<Extension.Available, MutableList<Long>> {
        byId.forEach { (id, extension) -> if (extension != null) getOrPut(extension) { mutableListOf() } += id }
    }
}

/** Getting sources, by their ids. */
data class Getting(
    val running: Boolean = false,
    val wanted: Set<Long> = emptySet(),
    val arrived: Set<Long> = emptySet(),
    val failed: Set<Long> = emptySet(),
    /** The user said no to Android's question; they are still missing. */
    val declined: Set<Long> = emptySet(),
    /** No store answered. */
    val unreachable: Boolean = false,
    /** The app may not install anything. */
    val refused: Boolean = false,
)

/**
 * [act]s on each in order, [atOnce] of them at a time, and does [then] with what came of it without holding up the next.
 */
internal suspend fun <T, R> List<T>.inTurn(
    atOnce: Int,
    act: suspend (T) -> R,
    then: suspend (T, R) -> Unit,
) = coroutineScope {
    val turns = Semaphore(atOnce)
    forEach { item ->
        turns.acquire()
        launch {
            val result = try {
                act(item)
            } finally {
                turns.release()
            }
            then(item, result)
        }
    }
}

/** The sources library series come from that aren't here, and getting them. */
@OptIn(ExperimentalCoroutinesApi::class)
@Inject
@SingleIn(AppScope::class)
class MissingSources(
    private val extensions: ExtensionManager,
    private val downloadManager: DownloadManager,
    private val getChapter: GetChapter,
    private val getManga: GetManga,
    private val db: NeiroDb,
    private val permission: InstallPermission,
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The one read last first, without those only locked series come from. Null until it's known. */
    val missing: StateFlow<List<Long>?> = combine(
        db.followed("manga", "history").map {
            // A restore writes all the time
            delay(300.milliseconds)
            db.query(
                """
                SELECT m.id, m.source_id FROM manga m LEFT JOIN history h ON h.manga_id = m.id
                WHERE m.user_favorite_at IS NOT NULL GROUP BY m.id ORDER BY MAX(COALESCE(h.read_at, 0)) DESC
                """,
            ) { getLong(0)!! to getLong(1)!! }
        },
        HiddenSeries.hidden,
        loaded(),
    ) { series, hidden, loaded ->
        series.filter { it.first !in hidden }.map { it.second }.distinct()
            .filter { it != LocalSource.ID && it !in loaded }
    }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    /** The sources the stores have, empty until they were asked. */
    val listed: StateFlow<Set<Long>> = extensions.availableExtensionsFlow
        .map { list -> list.flatMapTo(HashSet()) { extension -> extension.sources.map { it.id } } }
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptySet())

    private val _getting = MutableStateFlow(Getting())
    val getting: StateFlow<Getting> = _getting.asStateFlow()

    private var job: Job? = null

    /**
     * Gets the extensions of [sources] from the stores in that order: three at a time, or one by one where Android asks
     * for each.
     */
    fun get(sources: List<Long>) {
        if (job?.isActive == true) return
        _getting.value = Getting(running = true, wanted = sources.toSet())
        job = scope.launch {
            try {
                extensions.findAvailableExtensions()
                val available = withTimeoutOrNull(2.seconds) {
                    extensions.availableExtensionsFlow.first { it.isNotEmpty() }
                }
                if (available == null) {
                    _getting.update { it.copy(unreachable = true) }
                    return@launch
                }
                val listings = listingsFor(sources, available)
                _getting.update { it.copy(wanted = listings.values.flatten().toSet()) }
                if (listings.isNotEmpty() && !permission.await(sources)) {
                    _getting.update { it.copy(refused = true) }
                    return@launch
                }
                listings.entries.toList().inTurn(
                    atOnce = if (permission.asksEachTime) 1 else 3,
                    act = { (extension) -> install(extension) },
                    then = { (_, ids), step ->
                        val hasArrived = step == InstallStep.Installed && arrive(ids)
                        _getting.update {
                            when {
                                hasArrived -> it.copy(arrived = it.arrived + ids)
                                step == InstallStep.Idle -> it.copy(declined = it.declined + ids)
                                else -> it.copy(failed = it.failed + ids)
                            }
                        }
                    },
                )
            } finally {
                _getting.update { it.copy(running = false) }
            }
        }
    }

    fun cancel() {
        job?.cancel()
    }

    /** Whether [series] can be read on without its source. */
    internal suspend fun isDownloaded(series: HomeSeries): Boolean {
        val chapter = getChapter.await(series.chapterId) ?: return false
        val manga = getManga.await(series.mangaId) ?: return false
        return downloadManager
            .isChapterDownloaded(chapter.name, chapter.scanlator, chapter.url, manga.title, manga.source)
    }

    /** Goes on with what the app was ended over while it asked to install. */
    fun goOn() {
        val sources = permission.leftOver()
        if (sources.isNotEmpty()) get(sources)
    }

    /** What came of installing [extension]: Idle when the user said no. */
    private suspend fun install(extension: Extension.Available): InstallStep {
        while (true) {
            AppInFront.back()
            val step = try {
                merge(extensions.installExtension(extension), questionLost()).first { it == null || it.isCompleted() }
            } catch (e: CancellationException) {
                extensions.cancelInstallUpdateExtension(extension)
                throw e
            } catch (e: Exception) {
                logcat(LogPriority.WARN, e) { "Getting ${extension.pkgName} failed" }
                InstallStep.Error
            }
            if (step != null) return step
            // Asks again. The question before ends as a no, which mustn't be taken for the next one's answer
            extensions.cancelInstallUpdateExtension(extension)
            delay(1.seconds)
        }
    }

    /** Emits when the user left the app over Android's question and is back without an answer. */
    private fun questionLost(): Flow<InstallStep?> = flow {
        if (!permission.asksEachTime) return@flow
        AppInFront.gone()
        AppInFront.back()
        // An answer given meanwhile arrives first
        delay(3.seconds)
        emit(null)
    }

    /** Whether the sources [ids] are there, now that their extension is installed. */
    private suspend fun arrive(ids: List<Long>): Boolean {
        val hasArrived = withTimeoutOrNull(10.seconds) { loaded().first { it.containsAll(ids) } } != null
        if (hasArrived) loadCoversAgain(ids)
        return hasArrived
    }

    /** Many covers only load as their source asks for them; one that failed is tried again once it seems another. */
    private suspend fun loadCoversAgain(sources: List<Long>) {
        val _ = db.execute(
            "UPDATE manga SET state_cover_last_modified = ? WHERE source_id IN (${sources.joinToString()})",
            System.currentTimeMillis(),
        )
        db.mihonChanged("manga")
    }

    private fun loaded(): Flow<Set<Long>> = extensions.loadedExtensionsFlow
        .map { loaded -> loaded.flatMapTo(HashSet()) { extension -> extension.sources.map { it.id } } }
}

/** What stands where Continue would fail: [get] asks the stores for the series' source, [running] while they are asked. */
@Immutable
internal class GetSource(val running: Boolean, val get: () -> Unit)

/** Null where [series] can be read on: its source is here, or its chapter is downloaded. */
@Composable
internal fun rememberGetSource(series: HomeSeries): GetSource? {
    val context = LocalContext.current
    val resultEventBus = LocalResultEventBus.current
    val sources = remember { context.metroGraph<SetupGraph>().missingSources }
    val missing by sources.missing.collectAsStateWithLifecycle()
    val getting by sources.getting.collectAsStateWithLifecycle()
    val listed by sources.listed.collectAsStateWithLifecycle()
    val hasNoStore = currentNeeds().any { it is Need.NoStore }
    val source = series.key.source
    val isMissing = missing?.contains(source) == true && (listed.isEmpty() || source in listed)
    val isDownloaded by produceState(true, series.chapterId, isMissing) {
        value = !isMissing || withContext(Dispatchers.IO) { sources.isDownloaded(series) }
    }
    if (!isMissing || isDownloaded) return null
    return GetSource(getting.running && source in getting.wanted) {
        if (hasNoStore) {
            // Where to add one
            resultEventBus.sendResult<TabEvent>(result = TabEvent.Browse())
        } else {
            sources.get(listOf(source))
        }
    }
}
