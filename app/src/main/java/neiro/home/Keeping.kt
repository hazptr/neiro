package neiro.home

import neiro.discover.TryNextSeries
import neiro.discover.TryNextSeries.Reason

/** With [open] at [index] when it was a suggestion and, added since, isn't: it would go to another place, or nowhere. */
internal fun List<TryNextSeries>.keeping(open: TryNextSeries, index: Int): List<TryNextSeries> {
    val now = find { it.mangaId == open.mangaId }
    if (now != null && (now.reason is Reason.Like) == (open.reason is Reason.Like)) return this
    return (this - listOfNotNull(now).toSet()).toMutableList().apply { add(index.coerceIn(0, size), open) }
}
