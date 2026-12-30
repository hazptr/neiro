package neiro.place

import androidx.compose.runtime.Immutable
import tachiyomi.domain.chapter.model.Chapter

/** Where a series stands: the chapter its button and its picture are of, and the page in it. */
@Immutable
data class SeriesStand(
    val kind: Kind,
    /** Null only without chapters, or with all of them hidden. */
    val chapter: Chapter? = null,
    /** By index; [LAST] for the last one. */
    val page: Int = 0,
    /** Where the series begins, for reading it again. */
    val first: Chapter? = null,
    /** Only downloaded chapters may be read and there is none to go on with. */
    val isMissing: Boolean = false,
) {
    enum class Kind { NOT_STARTED, MIDDLE, UP_TO_DATE, FINISHED, EMPTY }

    companion object {
        const val LAST = Int.MAX_VALUE

        /** From the [place] in a series, [complete] when no more chapters come. */
        fun of(place: Place, complete: Boolean): SeriesStand {
            val next = place.target
            val anchor = place.anchor
            val start = place.downloaded?.firstOrNull() ?: place.first
            return when {
                next != null -> SeriesStand(
                    kind = Kind.MIDDLE,
                    chapter = next,
                    page = if (next.read) 0 else next.lastPageRead,
                    first = place.first,
                    isMissing = place.isMissing,
                )

                // With every chapter hidden there is nowhere to stand
                anchor != null && place.first != null -> SeriesStand(
                    kind = if (complete) Kind.FINISHED else Kind.UP_TO_DATE,
                    chapter = anchor,
                    page = LAST,
                    first = start,
                    isMissing = complete && place.isMissing,
                )

                start != null ->
                    SeriesStand(Kind.NOT_STARTED, start, start.lastPageRead, start, place.isMissing)

                else -> SeriesStand(Kind.EMPTY)
            }
        }
    }
}
