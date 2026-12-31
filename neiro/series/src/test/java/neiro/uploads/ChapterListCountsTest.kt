package neiro.uploads

import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZoneContext
import neiro.db.TestDatabase
import org.junit.jupiter.api.Test
import tachiyomi.data.chapter.ChapterRepositoryImpl
import tachiyomi.data.manga.MangaRepositoryImpl
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.asMangaCover
import tachiyomi.domain.updates.model.UpdatesWithRelations

class ChapterListCountsTest {

    private val one = ChapterListFilter.Settings(
        emptySet(),
        ChapterUploads.Mode.ONE_PER_CHAPTER,
        emptyList(),
        emptySet(),
    )

    @Test
    fun `uploads of one number count once, however it is written`() {
        for (numbers in listOf(listOf("5", "5.0"), listOf("19a", "19.1"), listOf("19.1", "19a"))) {
            withClue(numbers) { shownOf(numbers) shouldBe (1L to 1) }
        }
    }

    @Test
    fun `a letter's number is not the whole one`() {
        shownOf(listOf("19", "19a")) shouldBe (2L to 2)
        shownOf(listOf("19a", "19b")) shouldBe (2L to 2)
    }

    /** What the badge counts and how many rows Updates has, for a series with an upload of each of [numbers]. */
    private fun shownOf(numbers: List<String>): Pair<Long, Int> = TestDatabase().use { data ->
        val mangas = MangaRepositoryImpl(data.database, TimeZoneContext.System, data.edits)
        val chapters = ChapterRepositoryImpl(data.database)
        val shown = ShownUploads({ one }, flowOf(Unit), mangas, chapters, data.db)
        val settings: suspend (List<Manga>) -> Map<Long, ChapterListFilter.Settings> =
            { all -> all.associate { it.id to one } }
        val counts = ChapterListCounts(settings, flowOf(Unit), shown, mangas, Dispatchers.Default)
        runBlocking {
            data.manga(1, favorite = true)
            data.exec("UPDATE manga SET remote_memo = CAST('{}' AS BLOB)")
            val uploads = numbers.mapIndexed { index, number ->
                Chapter.create().copy(
                    mangaId = 1,
                    url = "/$number",
                    number = number,
                    scanlators = listOf("Group $index"),
                )
            }
            val rows = chapters.updateFromRemote(emptyList(), uploads, emptyList())
            val cover = mangas.getMangaById(1).asMangaCover()
            val updates = rows.map {
                UpdatesWithRelations(1, "", it.id, it.name, null, it.url, false, false, 0, 1, it.dateFetch, cover)
            }
            counts.visible(mangas.getLibraryManga()).single().totalChapters to
                shown.updates(flowOf(updates)).first().size
        }
    }
}
