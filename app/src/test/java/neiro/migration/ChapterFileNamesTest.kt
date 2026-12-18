package neiro.migration

import eu.kanade.tachiyomi.data.download.DownloadProvider
import io.kotest.matchers.shouldBe
import io.mockk.mockk
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.library.service.LibraryPreferences

class ChapterFileNamesTest {

    @Test
    fun `a name the provider lists twice comes once`() {
        val provider =
            DownloadProvider(
                mockk(relaxed = true),
                mockk(relaxed = true),
                LibraryPreferences(InMemoryPreferenceStore()),
            )
        val chapter = Chapter.create().copy(
            name = "Chapter 1",
            scanlators = listOf("Alpha", "Beta"),
            url = "/chapter/1",
        )
        val all = provider.getValidChapterDirNames(chapter.name, chapter.scanlator, chapter.url)
        val names = provider.chapterFileNames(chapter)
        names shouldBe all.distinct()
        names.size shouldBe names.toSet().size
        // The name the downloader gives it
        names.first() shouldBe provider.getChapterDirName(chapter.name, chapter.scanlator, chapter.url)
    }
}
