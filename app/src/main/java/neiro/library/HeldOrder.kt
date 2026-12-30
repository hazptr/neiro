package neiro.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.flow.update
import neiro.tray.LibraryTray
import tachiyomi.domain.category.model.Category
import kotlin.math.abs

/**
 * Keeps the library's series in their places while some are selected or a tray is open: new ones go to the end. The sorted
 * order is back when that is over, or at once when the user asks for another list.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Inject
class HeldOrder {

    internal val hasTray = MutableStateFlow(false)

    /** Whether the order is to stay, going by the [selection] and the trays. A tray left open keeps it only while the app [isSeen]. */
    fun holds(selection: Flow<Set<Long>>, isSeen: Flow<Boolean> = isAppSeen()): Flow<Boolean> =
        combine(selection, hasTray, isSeen) { selected, hasTray, isSeen ->
            selected.isNotEmpty() || (hasTray && isSeen)
        }
            .distinctUntilChanged()

    /**
     * What [library] has, with how often the app came back to an open tray, which goes into what is asked by: the library is
     * read anew then, and that first list, with what an update brought meanwhile, comes sorted. The order stays from there on.
     */
    fun <T> sinceReturn(library: Flow<T>, isSeen: Flow<Boolean> = isAppSeen()): Flow<Pair<Int, T>> = isSeen
        // Started and resumed are one return
        .distinctUntilChanged()
        .filter { it }
        .scan(0) { returns, _ -> if (hasTray.value) returns + 1 else returns }
        .distinctUntilChanged()
        .flatMapLatest { returns -> library.map { returns to it } }

    /** Tells of the trays in the library. The covers go to their places only when the last has closed. */
    @Composable
    fun Follow(tray: LibraryTray) = LaunchedEffect(tray) {
        snapshotFlow { tray.isThere }.collect { isThere ->
            // It still moves in the frame it goes
            if (!isThere) withFrameNanos {}
            hasTray.update { isThere }
        }
    }

    private var asked: Any? = null
    private var shown = emptyMap<Long, View>()

    private class View(val flags: Long, val ids: List<Long>)

    /** The [sorted] views as they are to be shown. [asked] is what the user searches and filters by. */
    fun order(sorted: Map<Category, List<Long>>, asked: Any?, holds: Boolean): Map<Category, List<Long>> {
        val last = if (holds && asked == this.asked) shown else emptyMap()
        val ordered = sorted.mapValues { (view, ids) ->
            last[view.id]?.takeIf { it.flags == view.flags }?.let { kept(it.ids, ids) } ?: ids
        }
        this.asked = asked
        shown = ordered.entries.associate { (view, ids) -> view.id to View(view.flags, ids) }
        return ordered
    }

    internal companion object {
        private fun isAppSeen(): Flow<Boolean> =
            ProcessLifecycleOwner.get().lifecycle.currentStateFlow.map { it.isAtLeast(Lifecycle.State.STARTED) }

        /** The [sorted] ones in the order [shown], with new ones at the end. */
        fun kept(shown: List<Long>, sorted: List<Long>): List<Long> {
            if (shown == sorted) return sorted
            val left = LinkedHashSet(sorted)
            return shown.filter { left.remove(it) } + left
        }

        /**
         * Which of the series in sight, [seen], stays where it is as the order, [span] across, becomes [sorted]: null for the
         * first, which the list keeps to by itself. That one may be among the few that go elsewhere, and the list would go with
         * it. With a tray it is the series that is [open], unless all in sight keep their rows.
         */
        fun anchor(seen: List<Long>, sorted: List<Long>, open: Long? = null, span: Int = 1): Long? {
            val places = seen.map { sorted.indexOf(it) }
            if (open != null) {
                // What is seen begins with a whole row. The first of it may be under the bar, where the list doesn't keep to it
                val rows = places.mapIndexed { at, place -> if (place < 0) null else place / span - at / span }
                return open.takeIf { it in sorted && it in seen && (null in rows || rows.distinct().size > 1) }
            }
            if (places.isEmpty() || places[0] < 0) return null
            val ways = places.mapIndexedNotNull { at, place -> if (place < 0) null else at to place - at }
                .sortedBy { it.second }
            val (at, way) = ways[ways.size / 2]
            return if (abs(places[0] - way) < seen.size) null else seen[at]
        }
    }
}
