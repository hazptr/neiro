package neiro.live

import neiro.uploads.isReadable
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ContentAccess
import kotlin.time.Instant

/** The first of [chapters] that isn't locked for the user ([isLocked]); when all are, the first. */
internal fun firstFree(chapters: List<Chapter>, now: Instant, held: Set<Long> = emptySet()): Chapter? =
    chapters.firstOrNull { !it.isLocked(now, held) } ?: chapters.firstOrNull()

/** Whether it [isSold] and the user hasn't got it all the same: begun, or one of those [held], by id. */
internal fun Chapter.isLocked(now: Instant, held: Set<Long>): Boolean = isSold(now) && lastPageRead == 0 && id !in held

/** Whether its source says that it can't be read for free, or not yet. */
fun Chapter.isSold(now: Instant): Boolean =
    !isReadable(now) || (contentAccess == ContentAccess.Open && SOLD_MARKS.any { it in name })

/**
 * What extensions put in the name of a chapter that is sold, not free yet or gone, when they have no field for it: a
 * lock, banknotes, an hourglass, clocks and no entry signs.
 */
private val SOLD_MARKS = listOf(
    "\uD83D\uDD12",
    "\uD83D\uDCB4",
    "\uD83D\uDCB5",
    "\u23F3",
    "\uD83D\uDD50",
    "\uD83D\uDD51",
    "\uD83D\uDEAB",
    "\u26D4",
)
