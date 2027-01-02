package neiro.place

import kotlinx.datetime.LocalDate
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaStatus

/** Whether nothing more comes of such a series. */
val MangaStatus.isOver: Boolean get() = this == MangaStatus.Completed || this == MangaStatus.PublishingFinished

/** Whether a next chapter of such a series is waited for. Many sources don't name a status. */
val MangaStatus.goesOn: Boolean get() = this == MangaStatus.Ongoing || this == MangaStatus.Unknown

/** The day its source usually has the next chapter, of a series that goes on. */
val Manga.nextChapter: LocalDate? get() = nextUpdate?.takeIf { status.goesOn }
