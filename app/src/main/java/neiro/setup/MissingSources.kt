package neiro.setup

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.icerock.moko.resources.StringResource
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.extension.model.InstallStep
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import mihon.core.metro.metroGraph
import mihon.domain.extension.interactor.GetExtensionStores
import neiro.browse.AddStoreDialog
import neiro.browse.BrowsePreferences
import neiro.data.db.NeiroDb
import neiro.downloads.DownloadedOnly
import neiro.downloads.SeriesFiles
import neiro.library.HiddenSeries
import tachiyomi.domain.chapter.interactor.GetChapter
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.i18n.MR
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

/** How a source that isn't here can be had: from a store, once there is one, or its series move to another. */
internal enum class SourceWay { GET, STORE, MIGRATE }

internal fun sourceWay(source: Long, hasStores: Boolean, listed: Listed): SourceWay = when {
    !hasStores -> SourceWay.STORE
    !listed.isAll || source in listed.sources -> SourceWay.GET
    else -> SourceWay.MIGRATE
}

/** The [sources] the stores have; not [isAll] until each was asked and answered. */
data class Listed(val sources: Set<Long> = emptySet(), val isAll: Boolean = false)

/**
 * The sources of those [installed] that the content warnings the user chose leave out. They aren't loaded, so their
 * sources are those [known] of their package, or what the stores have of it.
 */
internal fun leftOut(
    installed: List<Extension.NotLoaded>,
    known: Map<String, Set<Long>>,
    available: List<Extension.Available>,
): Set<Long> = installed.filter { it.reason == Extension.NotLoaded.Reason.Filtered }.flatMapTo(HashSet()) { extension ->
    known[extension.pkgName]
        ?: available.filter { it.pkgName == extension.pkgName }.flatMap { it.sources }.map { it.id }
}

/** Getting sources, by their ids. */
data class Getting(
    val running: Boolean = false,
    val wanted: Set<Long> = emptySet(),
    val arrived: Set<Long> = emptySet(),
    val failed: Set<Long> = emptySet(),
    /** The user said no to Android's question; they are still missing. */
    val declined: Set<Long> = emptySet(),
    /** No store answered, or one that may have them didn't. */
    val unreachable: Boolean = false,
    /** The app may not install anything. */
    val refused: Boolean = false,
)

/** The sources library series come from that aren't here, and getting them. */
@Inject
@SingleIn(AppScope::class)
class MissingSources(
    private val extensions: ExtensionManager,
    private val files: SeriesFiles,
    private val downloads: DownloadedOnly,
    private val getChapter: GetChapter,
    private val getManga: GetManga,
    private val db: NeiroDb,
    private val permission: InstallPermission,
    sourceManager: SourceManager,
    stores: GetExtensionStores,
    browsePreferences: BrowsePreferences,
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Those that are here, once they are loaded. */
    private val here: Flow<Set<Long>> = sourceManager.sources.map { all -> all.mapTo(HashSet()) { it.id } }

    /** Whether there is any but the one for files on the phone. */
    val hasSources: Flow<Boolean> = here.map { all -> all.any { it != LocalSource.ID } }.distinctUntilChanged()

    val hasStores: Flow<Boolean> = stores.subscribe().map { it.isNotEmpty() }.distinctUntilChanged()

    /** As [here], with those the user left out himself: neither are missing. */
    private val settled: Flow<Set<Long>> = combine(
        here,
        extensions.notLoadedExtensionsFlow,
        browsePreferences.extensionSources(),
        extensions.availableExtensionsFlow,
    ) { here, notLoaded, known, available -> here + leftOut(notLoaded, known, available) }.distinctUntilChanged()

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
        settled,
    ) { series, hidden, settled ->
        series.filter { it.first !in hidden }.map { it.second }.distinct().filter { it !in settled }
    }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    val listed: StateFlow<Listed> = extensions.availableExtensionsFlow
        .map { list ->
            val sources = list.flatMapTo(HashSet()) { extension -> extension.sources.map { it.id } }
            Listed(sources, isAll = list.isNotEmpty() && !extensions.hasSilentStore)
        }
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), Listed())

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
                val wanted = listings.values.flatten().toSet()
                val isUnreachable = extensions.hasSilentStore && !wanted.containsAll(sources)
                _getting.update { it.copy(wanted = wanted, unreachable = isUnreachable) }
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

    /** What failed last isn't said any longer. */
    fun forgetFailure() {
        _getting.update { if (it.running) it else Getting() }
    }

    /** How [source] can be had, null while it is here. */
    internal fun wayTo(source: Long): Flow<SourceWay?> =
        combine(settled, hasStores, listed) { settled, hasStores, listed ->
            if (source in settled) null else sourceWay(source, hasStores, listed)
        }.distinctUntilChanged()

    /** As [wayTo] the [source] of the series [mangaId], null too while its chapter [chapterId] can be read without. */
    internal fun wayTo(source: Long, mangaId: Long, chapterId: Long?): Flow<SourceWay?> =
        combine(wayTo(source), files.changes) { way, _ ->
            way?.takeUnless { chapterId != null && isDownloaded(mangaId, chapterId) }
        }.distinctUntilChanged().flowOn(Dispatchers.IO)

    /** Whether [source] is here. */
    internal fun isHere(source: Long): Flow<Boolean> = here.map { source in it }.distinctUntilChanged()

    private suspend fun isDownloaded(mangaId: Long, chapterId: Long): Boolean {
        val chapter = getChapter.await(chapterId) ?: return false
        val manga = getManga.await(mangaId) ?: return false
        return downloads.stored(manga, listOf(chapter)).isNotEmpty()
    }

    /** Goes on with what the app was ended over while it asked to install. */
    fun goOn() {
        val sources = permission.leftOver()
        if (sources.isNotEmpty()) get(sources)
    }

    /** What came of installing [extension]: Idle when the user said no. */
    private suspend fun install(extension: Extension.Available): InstallStep = awaitInstall(
        asks = permission.asksEachTime,
        start = { extensions.installExtension(extension) },
        cancel = { extensions.cancelInstallUpdateExtension(extension) },
    )

    /** Whether the sources [ids] are there, now that their extension is installed. */
    private suspend fun arrive(ids: List<Long>): Boolean {
        val hasArrived = withTimeoutOrNull(10.seconds) { here.first { it.containsAll(ids) } } != null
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
}

/**
 * What stands where a series would fail: [label] is how its source can be had, [get] does that; [running] while one is
 * got.
 */
@Immutable
internal class GetSource(val label: StringResource, val running: Boolean, val get: () -> Unit)

/**
 * Null where the chapter [chapterId] of the series [mangaId] can be read on: [source] is here, or the chapter is
 * downloaded. [onMigrate] is for one no store has. [says]: what came of it, where no line over the tabs does.
 */
@Composable
internal fun rememberGetSource(
    source: Long,
    mangaId: Long,
    chapterId: Long?,
    onMigrate: (() -> Unit)?,
    says: Boolean = false,
): GetSource? {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sources = remember { context.metroGraph<SetupGraph>().missingSources }
    val way by remember(source, mangaId, chapterId) { sources.wayTo(source, mangaId, chapterId) }
        .collectAsStateWithLifecycle(null)
    val getting by sources.getting.collectAsStateWithLifecycle()
    var addsStore by remember { mutableStateOf(false) }
    if (addsStore) AddStoreDialog(onDismissRequest = { addsStore = false })
    val (label, act) = when (way) {
        null -> return null

        SourceWay.STORE -> MR.strings.neiro_browse_add_store to { addsStore = true }

        SourceWay.MIGRATE -> MR.strings.action_migrate to (onMigrate ?: return null)

        SourceWay.GET -> MR.strings.neiro_sources_get_one to {
            sources.get(listOf(source))
            if (says) {
                scope.launch {
                    sources.getting.first { !it.running }.failure(source)?.let { context.toast(it) }
                }
            }
        }
    }
    LaunchedEffect(Unit) { sources.goOn() }
    return GetSource(label, getting.running, act)
}

/** Why [source] didn't come, null when it did, or the user said no. */
private fun Getting.failure(source: Long): StringResource? = when {
    unreachable -> MR.strings.neiro_sources_unreachable
    refused -> MR.strings.neiro_sources_not_allowed
    source in failed -> MR.strings.neiro_not_downloaded
    else -> null
}
