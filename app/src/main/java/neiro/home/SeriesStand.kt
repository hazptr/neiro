package neiro.home

import androidx.compose.runtime.Immutable
import tachiyomi.domain.chapter.model.Chapter

/** Where a series stands: the chapter its button and its picture are of, and the page in it. */
@Immutable
data class SeriesStand(
    val kind: Kind,
    /** Null only without chapters. */
    val chapter: Chapter? = null,
    /** By index; [LAST] for the last one. */
    val page: Int = 0,
    /** Where the series begins, for reading it again. */
    val first: Chapter? = null,
    /** The unread chapters from [chapter] on, in reading order: what comes next. */
    val ahead: List<Chapter> = emptyList(),
) {
    enum class Kind { NOT_STARTED, MIDDLE, UP_TO_DATE, FINISHED, EMPTY }

    companion object {
        const val LAST = Int.MAX_VALUE

        /** From the [place] in a series, [complete] when no more chapters come. */
        fun of(place: Place, complete: Boolean): SeriesStand {
            val next = place.next
            val anchor = place.anchor
            return when {
                next != null ->
                    SeriesStand(Kind.MIDDLE, next, if (next.read) 0 else next.lastPageRead, place.first, place.ahead)
                anchor != null -> SeriesStand(
                    kind = if (complete) Kind.FINISHED else Kind.UP_TO_DATE,
                    chapter = anchor,
                    page = LAST,
                    first = place.first,
                )
                place.first != null ->
                    SeriesStand(Kind.NOT_STARTED, place.first, place.first.lastPageRead, place.first, place.ahead)
                else -> SeriesStand(Kind.EMPTY)
            }
        }
    }
}
