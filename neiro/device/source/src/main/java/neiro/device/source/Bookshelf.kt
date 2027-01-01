package neiro.device.source

import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import eu.kanade.tachiyomi.source.online.HttpSource

/**
 * The series of the checks' own server on the phone (`neiro.device.Site`), which answers in lines. The name puts it first
 * in the app's lists, whatever else is installed.
 */
class Bookshelf : HttpSource() {
    override val name = "A bookshelf"

    @Suppress("OVERRIDE_DEPRECATION")
    override val lang = "en"
    override val baseUrl = "http://127.0.0.1:47110"
    override val supportsLatest = false

    override suspend fun getPopularManga(page: Int) = MangasPage(emptyList(), hasNextPage = false)

    override suspend fun getLatestUpdates(page: Int) = getPopularManga(page)

    override suspend fun getSearchManga(page: Int, query: String, filters: FilterList) = getPopularManga(page)

    override suspend fun getMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean,
    ): SMangaUpdate {
        val listed = lines(manga.url).mapIndexed { index, line ->
            SChapter.create().apply {
                url = line.substringBefore(' ')
                name = line.substringAfter(' ')
                number = "${index + 1}"
            }
        }
        // The newest comes first
        return SMangaUpdate(manga, listed.reversed())
    }

    override suspend fun getPageList(chapter: SChapter): List<Page> =
        lines(chapter.url).map { Page(imageUrl = baseUrl + it) }

    private suspend fun lines(path: String): List<String> =
        client.newCall(GET(baseUrl + path, headers)).awaitSuccess().use { it.body.string().lines() }
}
