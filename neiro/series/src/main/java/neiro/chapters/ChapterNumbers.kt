package neiro.chapters

import mihon.core.common.MangaOrdinal
import tachiyomi.domain.chapter.model.Chapter

/** The number as Neiro reckons with it: 1.10 is 1.1 and 19a is 19.1, where Mihon tells them apart. -1 when unknown. */
val Chapter.chapterNumber: Double get() = number.toNumber()

val Chapter.isRecognizedNumber: Boolean get() = chapterNumber >= 0

/** -1 when unknown. */
fun MangaOrdinal?.toNumber(): Double = this?.value?.takeUnless(Double::isNaN) ?: -1.0

/** A number kept as text, e.g. in a Neiro table; -1 when it is none. */
fun String?.toChapterNumber(): Double = this?.let(MangaOrdinal::parse).toNumber()
