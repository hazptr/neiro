package neiro.match

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import neiro.series.SeriesSettings
import tachiyomi.core.common.preference.Preference
import tachiyomi.domain.manga.model.Manga

/**
 * The series page's unmatched chip closed per series, one of its [SeriesSettings]: the newest unmatched row (by id, rows
 * of a later migration get higher ones) when it was closed. A chip shows again once a row newer than that is unmatched;
 * the rows themselves stay.
 */
@Inject
@SingleIn(AppScope::class)
class MatchDismissals(private val settings: SeriesSettings) {

    /** Up to which row id [manga]'s chip is closed; 0 when it isn't. */
    fun dismissedUpTo(manga: Manga): Preference<Long> = settings.preference(
        manga,
        SeriesSettings.UNMATCHED_DISMISSED,
        0L,
        encode = { it.takeIf { id -> id > 0 }?.toString() },
        decode = { it.toLongOrNull() ?: 0L },
    )

    /** Closes [manga]'s chip for its unmatched rows [rowIds]. */
    fun dismiss(manga: Manga, rowIds: Collection<Long>) {
        val newest = rowIds.maxOrNull() ?: return
        val preference = dismissedUpTo(manga)
        if (newest > preference.get()) preference.set(newest)
    }

    companion object {
        /** Whether a chip for unmatched rows [rowIds] shows, closed up to [dismissedUpTo]. */
        fun shown(rowIds: Collection<Long>, dismissedUpTo: Long): Boolean = rowIds.any { it > dismissedUpTo }
    }
}
