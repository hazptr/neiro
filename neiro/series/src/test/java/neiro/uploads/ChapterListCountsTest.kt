package neiro.uploads

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZoneContext
import neiro.db.TestDatabase
import org.junit.jupiter.api.Test
import tachiyomi.data.chapter.ChapterRepositoryImpl
import tachiyomi.data.manga.MangaRepositoryImpl
import tachiyomi.domain.chapter.model.Chapter

class ChapterListCountsTest {

    private val one = ChapterListFilter.Settings(
        emptySet(),
        ChapterUploads.Mode.ONE_PER_CHAPTER,
        emptyList(),
        emptySet(),
    )

    @Test
    fun `uploads of one number count once, however it is written`(): Unit = TestDatabase().use { data ->
        val mangas = MangaRepositoryImpl(data.database, TimeZoneContext.System)
        val chapters = ChapterRepositoryImpl(data.database)
        val shown = ShownUploads({ one }, flowOf(Unit), mangas, chapters, data.db)
        val counts =
            ChapterListCounts({ all ->
                all.associate { it.id to one }
            }, flowOf(Unit), shown, mangas, Dispatchers.Default)
        runBlocking {
            data.manga(1, favorite = true)
            data.exec("UPDATE manga SET remote_memo = CAST('{}' AS BLOB)")
            val uploads = listOf("5" to "Alpha", "5.0" to "Beta").map { (number, group) ->
                Chapter.create().copy(mangaId = 1, url = "/$number", number = number, scanlators = listOf(group))
            }
            chapters.updateFromRemote(emptyList(), uploads, emptyList()).size shouldBe 2
            counts.visible(mangas.getLibraryManga()).single().totalChapters shouldBe 1
        }
    }
}
