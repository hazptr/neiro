package neiro.uploads

import eu.kanade.tachiyomi.ui.manga.ChapterList
import tachiyomi.domain.manga.model.Manga

/** The rows of a series' page. */
object PageRows {

    /** The rows of the page of [manga] out of [items], all it was given, each with its other uploads: [SeriesChapters.page]. */
    fun of(
        items: List<ChapterList.Item>,
        manga: Manga,
        settings: ChapterListFilter.Settings,
        onlyDownloaded: Boolean,
        listed: ChapterListFilter.Listed = ChapterListFilter.list(items.map { it.chapter }, settings),
    ): List<ChapterList.Item> {
        val byId = items.associateBy { it.id }
        return SeriesChapters.page(
            manga = manga,
            chapters = items.map { it.chapter },
            settings = settings,
            downloaded = items.filter { it.isDownloaded }.mapTo(HashSet()) { it.id },
            onlyDownloaded = onlyDownloaded,
            listed = listed,
        ).map { row ->
            val item = byId.getValue(row.id)
            listed.others(row.id).let { if (it.isEmpty()) item else item.copy(others = it) }
        }
    }
}
