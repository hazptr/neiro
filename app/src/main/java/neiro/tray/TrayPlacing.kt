package neiro.tray

/** Where the tray goes among a view's series, and how the list moves for it. Positions in pixels of the list. */
object TrayPlacing {

    /** How many of [count] series come before the tray of the one at [index]: its row, [span] across, whole. */
    fun after(index: Int, span: Int, count: Int): Int {
        val across = span.coerceAtLeast(1)
        return ((index / across + 1) * across).coerceAtMost(count)
    }

    /**
     * How far the tapped row, from [rowTop] to [rowBottom], goes up so a tray [height] tall fits under it and
     * above [bottom]: nothing when it fits, and only to [top] with the whole row in sight, or half of it when even that
     * isn't enough.
     */
    fun lift(rowTop: Int, rowBottom: Int, height: Int, top: Int, bottom: Int): Int =
        (rowBottom + height - bottom).coerceIn(0, (rowTop + (rowBottom - rowTop) / 2 - top).coerceAtLeast(0))
}
