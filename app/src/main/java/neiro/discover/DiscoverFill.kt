package neiro.discover

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.extension.ExtensionManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import logcat.LogPriority
import neiro.related.RelatedTitlesStore
import neiro.related.RelatedTitlesSupport
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import kotlin.time.Duration.Companion.seconds

/**
 * Fills Try next once for a library that came with a restore or from a Neiro without it: asks for the related titles of
 * the [DiscoverFetch.SERIES] series read last whose source gives them and that have none, as [DiscoverFetch] would.
 * Series whose source isn't here yet take what is left of those once it is.
 */
@SingleIn(AppScope::class)
class DiscoverFill internal constructor(
    /** How many series may still be asked for, then the ids of those that may; not set before the first start. */
    private val state: Preference<String>,
    /** The series read lately; false: also those whose source can't be used. */
    private val reading: suspend (usable: Boolean) -> List<ReadSeries>,
    /** Whether a request is what a series needs: its source answers one, and nothing is stored. */
    private val lacks: suspend (Manga) -> Boolean,
    private val mayFetch: suspend (Manga) -> Boolean,
    private val fetch: suspend (Manga) -> Unit,
    /** Emits at once and when sources come. */
    private val sources: Flow<Any>,
) {

    @Inject
    constructor(
        preferenceStore: PreferenceStore,
        discovery: Discovery,
        discoverFetch: DiscoverFetch,
        relatedTitles: RelatedTitlesStore,
        sourceManager: SourceManager,
        extensionManager: ExtensionManager,
    ) : this(
        state = preferenceStore.getString(Preference.appStateKey("neiro_discover_fill"), ""),
        reading = discovery::reading,
        lacks = {
            RelatedTitlesSupport.fetchesFromLib(sourceManager.getOrStub(it.source)) &&
                relatedTitles.stored(it.id) == null
        },
        mayFetch = discoverFetch.mayFetch,
        fetch = discoverFetch.fetch,
        sources = extensionManager.loadedExtensionsFlow
            .map { loaded -> loaded.flatMapTo(HashSet()) { extension -> extension.sources.map { it.id } } }
            .distinctUntilChanged(),
    )

    private val restores = MutableStateFlow(0)

    private val filling: Job by lazy { CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { run() } }

    /** Fills from now on; again changes nothing. From the app's screen, since the crash screen's process can't. */
    fun start() {
        val _ = filling
    }

    /** Fills now, and as sources come. */
    @OptIn(FlowPreview::class)
    internal suspend fun run() = combine(sources, restores) { _, _ -> }
        // Getting sources brings them one by one
        .debounce(SETTLE)
        .conflate()
        .collect { pass() }

    /** A backup was restored: fills once more. */
    fun onRestored() {
        state.delete()
        restores.update { it + 1 }
    }

    private suspend fun pass() {
        if (!state.isSet()) save(DiscoverFetch.SERIES, reading(false).map { it.manga.id })
        var (left, owed) = load()
        if (owed.isEmpty()) return
        for ((manga) in reading(true)) {
            if (manga.id !in owed) continue
            val isAsked = lacks(manga)
            if (isAsked && !mayFetch(manga)) continue
            // Another restore ended meanwhile
            if (!state.isSet()) return
            owed = owed - manga.id
            if (isAsked) left--
            // Before the request, so being killed in it doesn't send it again
            save(left, owed)
            if (isAsked) {
                try {
                    fetch(manga)
                } catch (e: Throwable) {
                    currentCoroutineContext().ensureActive()
                    logcat(LogPriority.WARN, e) { "Discover: no related titles for ${manga.id}" }
                }
            }
            if (left == 0) return
        }
    }

    private fun save(left: Int, owed: List<Long>) =
        state.set(if (left == 0 || owed.isEmpty()) "" else (listOf(left.toLong()) + owed).joinToString(","))

    private fun load(): Pair<Int, List<Long>> {
        val saved = state.get().split(',').mapNotNull(String::toLongOrNull)
        return if (saved.isEmpty()) 0 to emptyList() else saved.first().toInt() to saved.drop(1)
    }

    internal companion object {
        val SETTLE = 3.seconds
    }
}

@ContributesTo(AppScope::class)
interface DiscoverGraph {
    val discoverFill: DiscoverFill
    val notInterested: NotInterested
}
