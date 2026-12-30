package neiro.updates

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.data.download.DownloadManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transform
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.minus
import neiro.library.HiddenSeries
import neiro.uploads.ShownUploads
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.TriState
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.manga.model.applyFilter
import tachiyomi.domain.updates.interactor.GetUpdates
import tachiyomi.domain.updates.model.UpdatesWithRelations
import tachiyomi.domain.updates.service.UpdatesPreferences
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * The unread chapters that came to the Updates list since it was last looked at: what it shows of them, while Mihon
 * counts every upload an update found.
 */
@SingleIn(AppScope::class)
class NewChapters internal constructor(
    preferenceStore: PreferenceStore,
    /** Mihon's own count: nothing is read while it is 0. */
    found: Flow<Int>,
    listed: () -> Flow<List<UpdatesWithRelations>>,
    shown: (Flow<List<UpdatesWithRelations>>) -> Flow<List<UpdatesWithRelations>>,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {

    @Inject
    constructor(
        preferenceStore: PreferenceStore,
        libraryPreferences: LibraryPreferences,
        updatesPreferences: UpdatesPreferences,
        getUpdates: GetUpdates,
        downloadManager: DownloadManager,
    ) : this(
        preferenceStore = preferenceStore,
        found = libraryPreferences.newUpdatesCount.changes(),
        listed = { updatesPreferences.listed(getUpdates, downloadManager) },
        shown = { ShownUploads.updates(HiddenSeries.updates(it)) },
    )

    private val seenAt = preferenceStore.getLong(Preference.appStateKey("neiro_new_seen"), 0)

    init {
        if (!seenAt.isSet()) seen()
    }

    private val scope = CoroutineScope(SupervisorJob())

    /** The newest first; null until read the first time. */
    val chapters: StateFlow<List<UpdatesWithRelations>?> = found
        .map { it > 0 }
        .distinctUntilChanged()
        .combine(seenAt.changes(), ::Pair)
        .flatMapLatest { (isAny, seenAt) ->
            if (!isAny) return@flatMapLatest flowOf(emptyList())
            val since = Instant.fromEpochMilliseconds(seenAt)
            val new = listed().map { items -> items.filter { !it.read && it.dateFetch > since } }
            shown(new.distinctUntilChanged())
        }
        .flowOn(Dispatchers.IO)
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    val count: StateFlow<Int> = chapters.map { it.orEmpty().size }
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), 0)

    /** The list is on screen. */
    fun seen() = seenAt.set(now())

    companion object {
        /** For Mihon's view model. */
        val instance: NewChapters by lazy { updatesGraph().newChapters }
    }
}

/** The Updates list as `UpdatesViewModel` reads it by these filters. */
internal fun UpdatesPreferences.listed(
    getUpdates: GetUpdates,
    downloadManager: DownloadManager,
): Flow<List<UpdatesWithRelations>> = combine(
    listOf(
        filterDownloaded,
        filterUnread,
        filterStarted,
        filterBookmarked,
        filterExcludedScanlators,
        filterIncludedCategories,
        filterExcludedCategories,
    ).map { it.changes() },
) { }.flatMapLatest {
    getUpdates.subscribe(
        Clock.System.now().minus(3, DateTimeUnit.MONTH, TimeZoneContext.System.currentTimeZone()),
        unread = filterUnread.get().wanted,
        started = filterStarted.get().wanted,
        bookmarked = filterBookmarked.get().wanted,
        hideExcludedScanlators = filterExcludedScanlators.get(),
        includedCategories = filterIncludedCategories.get(),
        excludedCategories = filterExcludedCategories.get(),
    ).transform {
        emit(it)
        // A library update writes chapters all the time
        delay(1.seconds)
    }
}.map { items ->
    val downloaded = filterDownloaded.get()
    items.filter {
        applyFilter(downloaded) {
            downloadManager.isChapterDownloaded(it.chapterName, it.scanlator, it.chapterUrl, it.mangaTitle, it.sourceId)
        }
    }
}

private val TriState.wanted: Boolean?
    get() = when (this) {
        TriState.DISABLED -> null
        TriState.ENABLED_IS -> true
        TriState.ENABLED_NOT -> false
    }
