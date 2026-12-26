package neiro.history

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** The series picked in History, by their ids. It has a series once. */
@Stable
class HistorySelection {

    var ids: Set<Long> by mutableStateOf(emptySet())
        private set

    val isOn: Boolean get() = ids.isNotEmpty()

    /** The one picked last, from where [hold] goes on. */
    private var last: Long? = null

    fun toggle(id: Long) {
        val picks = id !in ids
        ids = if (picks) ids + id else ids - id
        last = id.takeIf { picks }
    }

    /** Picks [id] and, when one was picked before, those between them in the [listed]. */
    fun hold(id: Long, listed: List<Long>) {
        val from = listed.indexOf(last ?: id)
        val to = listed.indexOf(id)
        ids = ids + if (from < 0 || to < 0) listOf(id) else listed.subList(minOf(from, to), maxOf(from, to) + 1)
        last = id
    }

    fun all(listed: List<Long>) {
        ids = listed.toSet()
    }

    fun invert(listed: List<Long>) {
        ids = listed.toSet() - ids
        last = null
    }

    /** What isn't [listed] any more can't stay picked. */
    fun keep(listed: List<Long>) {
        if (isOn) ids = ids intersect listed.toSet()
    }

    fun clear() {
        ids = emptySet()
        last = null
    }
}
