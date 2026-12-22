package neiro.library

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.history.model.HistoryWithRelations
import tachiyomi.domain.library.model.LibraryManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.updates.model.UpdatesWithRelations
import kotlin.time.Duration.Companion.seconds

/**
 * The library series locked library views keep out of sight, by id, for every screen that lists series: [hidden], the
 * series of the views locked right now (a view unlocked for this session shows its series again), and the locked
 * series, those of every view with a lock, unlocked or not, for what outlives the session (notifications, widgets,
 * exported files).
 *
 * The app publishes them once it has read the locks; until then the flows wait and the checks count every series as
 * hidden, so nothing shows a series before it is known not to be hidden.
 */
object HiddenSeries {

    private class Sets(
        val hidden: Set<Long>,
        val locked: Set<Long>,
        val hiddenBySource: Map<Long, Int>,
        val hiddenKeys: Set<SeriesKey>,
    )

    private val state = MutableStateFlow<Sets?>(null)

    private val known = state.filterNotNull()

    /** The series locked views hide right now. */
    val hidden: Flow<Set<Long>> = known.map { it.hidden }.distinctUntilChanged()

    /** The series of every view with a lock, unlocked or not. */
    val locked: Flow<Set<Long>> = known.map { it.locked }.distinctUntilChanged()

    /** The series locked views hide right now, by source and url, for lists of a source's titles. */
    val hiddenKeys: Flow<Set<SeriesKey>> = known.map { it.hiddenKeys }.distinctUntilChanged()

    /**
     * Publishes the series [hidden] now, the series of every locked view, [locked] ([hidden] is a subset), how many
     * of [hidden] each source has, [hiddenBySource], and [hidden] by source and url, [hiddenKeys].
     */
    fun publish(
        hidden: Set<Long>,
        locked: Set<Long>,
        hiddenBySource: Map<Long, Int> = emptyMap(),
        hiddenKeys: Set<SeriesKey> = emptySet(),
    ) {
        state.value = Sets(hidden, locked, hiddenBySource, hiddenKeys)
    }

    /** Forgets what was published, as before the locks are read. For tests. */
    fun reset() {
        state.value = null
    }

    /** Whether the series [mangaId] is hidden right now; true for every series until the locks are read. */
    fun isHidden(mangaId: Long): Boolean = state.value?.hidden?.contains(mangaId) ?: true

    /** Whether the series [mangaId] is hidden right now; null until the locks are read. */
    fun hiddenOrNull(mangaId: Long): Boolean? = state.value?.hidden?.contains(mangaId)

    /** Whether the series [mangaId] is in a locked view, unlocked or not; true until the locks are read. */
    fun isLocked(mangaId: Long): Boolean = state.value?.locked?.contains(mangaId) ?: true

    /** [isHidden], waiting a while for the locks when they are still unknown; true when they stay unknown. */
    suspend fun awaitIsHidden(mangaId: Long): Boolean = awaitSets()?.hidden?.contains(mangaId) ?: true

    /** The series hidden right now, waiting a while for the locks; null when they stay unknown. */
    suspend fun awaitHidden(): Set<Long>? = awaitSets()?.hidden

    /** [items] without the series hidden right now, waiting a while for the locks; none when they stay unknown. */
    suspend fun <T> awaitVisible(items: List<T>, mangaId: (T) -> Long): List<T> {
        val hidden = awaitSets()?.hidden ?: return emptyList()
        return if (hidden.isEmpty()) items else items.filterNot { mangaId(it) in hidden }
    }

    /** [items] without the series hidden right now, again on each change of either. */
    fun <T> filter(items: Flow<List<T>>, mangaId: (T) -> Long): Flow<List<T>> =
        combine(items, hidden) { list, ids -> if (ids.isEmpty()) list else list.filterNot { mangaId(it) in ids } }

    /** [items] without the series of any locked view, unlocked or not, again on each change of either. */
    fun <T> filterLocked(items: Flow<List<T>>, mangaId: (T) -> Long): Flow<List<T>> =
        combine(items, locked) { list, ids -> if (ids.isEmpty()) list else list.filterNot { mangaId(it) in ids } }

    /** The library without the hidden series. */
    fun library(items: Flow<List<LibraryManga>>): Flow<List<LibraryManga>> = filter(items) { it.id }

    /** Series without the hidden ones. */
    fun manga(items: Flow<List<Manga>>): Flow<List<Manga>> = filter(items) { it.id }

    /** Updates without the hidden series'. */
    fun updates(items: Flow<List<UpdatesWithRelations>>): Flow<List<UpdatesWithRelations>> =
        filter(items) { it.mangaId }

    /** Updates without any locked view's series', for the home screen widgets, which outlive the session. */
    fun widgetUpdates(items: Flow<List<UpdatesWithRelations>>): Flow<List<UpdatesWithRelations>> =
        filterLocked(items) { it.mangaId }

    /** History without the hidden series'. */
    fun history(items: Flow<List<HistoryWithRelations>>): Flow<List<HistoryWithRelations>> =
        filter(items) { it.mangaId }

    /**
     * Each source's library count in [items] without its hidden series; a source left with none is dropped. For the
     * counts by source (migration, Browse).
     */
    fun <T> sourceCounts(items: Flow<List<Pair<T, Long>>>, sourceId: (T) -> Long): Flow<List<Pair<T, Long>>> =
        combine(items, known.map { it.hiddenBySource }.distinctUntilChanged()) { list, hidden ->
            if (hidden.isEmpty()) {
                list
            } else {
                list.mapNotNull { (source, count) ->
                    val left = count - (hidden[sourceId(source)] ?: 0)
                    if (left > 0) source to left else null
                }
            }
        }

    /** [items], a source's titles, without the series hidden right now, by source and url ([hiddenKeys]). */
    fun <T> listed(items: List<T>, hiddenKeys: Set<SeriesKey>, key: (T) -> SeriesKey): List<T> =
        if (hiddenKeys.isEmpty()) items else items.filterNot { key(it) in hiddenKeys }

    /** [listed] with the series hidden now, waiting a while for the locks; none when they stay unknown. */
    suspend fun <T> awaitListed(items: List<T>, key: (T) -> SeriesKey): List<T> =
        awaitSets()?.let { listed(items, it.hiddenKeys, key) } ?: emptyList()

    /**
     * [items] without the series of any locked view, unlocked or not, for text that outlives the session; none while
     * the locks are still unknown.
     */
    fun <T> notifiable(items: List<T>, mangaId: (T) -> Long): List<T> {
        val locked = state.value?.locked ?: return emptyList()
        return if (locked.isEmpty()) items else items.filterNot { mangaId(it) in locked }
    }

    /** [count] new chapters of the series [mangaId] as notifications may count them: none for a locked series. */
    fun counted(mangaId: Long, count: Int): Int = if (state.value?.locked?.contains(mangaId) == false) count else 0

    /** [notifiable], waiting a while for the locks when they are still unknown (the app just started). */
    suspend fun <T> awaitNotifiable(items: List<T>, mangaId: (T) -> Long): List<T> {
        val locked = awaitSets()?.locked ?: return emptyList()
        return if (locked.isEmpty()) items else items.filterNot { mangaId(it) in locked }
    }

    /** What was published, waiting up to [LOCKS_WAIT] for it; null, logged, when it doesn't come. */
    private suspend fun awaitSets(): Sets? {
        state.value?.let { return it }
        return withTimeoutOrNull(LOCKS_WAIT) { known.first() }
            ?: null.also { logcat(LogPriority.WARN) { "View locks not read after $LOCKS_WAIT: series kept hidden" } }
    }

    private val LOCKS_WAIT = 10.seconds
}

/** A series as a source lists it: [source] and [url], which name it before it has a library id. */
data class SeriesKey(val source: Long, val url: String) {
    constructor(manga: Manga) : this(manga.source, manga.url)
}
