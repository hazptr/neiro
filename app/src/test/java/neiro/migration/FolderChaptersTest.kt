package neiro.migration

import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import neiro.chapters.chapterNumber
import org.junit.jupiter.api.Test

class FolderChaptersTest {

    @Test
    fun `a source folder gives its label and language`() {
        FolderChapters.label("Northwind Comics (EN)") shouldBe ("Northwind Comics" to "en")
        FolderChapters.label("Moonrise (PT-BR)") shouldBe ("Moonrise" to "pt-br")
        FolderChapters.label("Somewhere") shouldBe ("Somewhere" to null)
    }

    @Test
    fun `the row id of a source folder is stable, case aside, and differs between folders`() {
        FolderChapters.sourceId("Northwind Comics (EN)") shouldBe FolderChapters.sourceId("northwind comics (en)")
        FolderChapters.sourceId("Northwind Comics (EN)") shouldNotBe FolderChapters.sourceId("Moonrise (EN)")
        (FolderChapters.sourceId("X") >= 0) shouldBe true
    }

    @Test
    fun `a download's name splits into groups and chapter name, hash and cbz taken off`() {
        FolderChapters.parts("Alpha_Chapter 5.cbz") shouldBe (listOf("Alpha") to "Chapter 5")
        FolderChapters.parts("Alpha_Chapter 5_63d259.cbz") shouldBe (listOf("Alpha") to "Chapter 5")
        FolderChapters.parts("Alpha, Beta_Ch. 3_ Home") shouldBe (listOf("Alpha", "Beta") to "Ch. 3_ Home")
        FolderChapters.parts("Chapter 7") shouldBe (emptyList<String>() to "Chapter 7")
        FolderChapters.parts("_odd") shouldBe (emptyList<String>() to "_odd")
    }

    @Test
    fun `a folder of a multi-language source gives chapters no language`() {
        FolderChapters.chapters("Ember Peak", listOf("Alpha_Chapter 1.cbz"), language = "all")
            .keys.single().language shouldBe null
    }

    @Test
    fun `a folder's names become chapters, numbered from all names, newest first`() {
        val chapters = FolderChapters.chapters(
            "Ember Peak",
            listOf("Alpha_Chapter 2.cbz", "Alpha_Chapter 10", "Alpha_Chapter 1.cbz", "Beta_Omake.cbz"),
            language = "en",
        )
        val byFile = chapters.entries.associate { (chapter, file) -> file to chapter }
        byFile.getValue("Alpha_Chapter 10").chapterNumber shouldBe 10.0
        byFile.getValue("Alpha_Chapter 1.cbz").chapterNumber shouldBe 1.0
        byFile.getValue("Alpha_Chapter 2.cbz").let {
            it.name shouldBe "Chapter 2"
            it.scanlators shouldBe listOf("Alpha")
            it.url shouldBe "Alpha_Chapter 2"
            it.language shouldBe "en"
        }
        // Natural order, newest first, ids negative and distinct
        chapters.values.toList() shouldBe
            listOf("Beta_Omake.cbz", "Alpha_Chapter 10", "Alpha_Chapter 2.cbz", "Alpha_Chapter 1.cbz")
        chapters.keys.map { it.sourceOrder } shouldBe listOf(0L, 1L, 2L, 3L)
        chapters.keys.map { it.id }.all { it < -1 } shouldBe true
        chapters.keys.map { it.id }.toSet().size shouldBe 4
    }
}
