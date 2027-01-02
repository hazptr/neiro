package neiro.explorer

import io.kotest.matchers.shouldBe
import mihon.core.common.MangaOrdinal
import neiro.downloads.FolderRef
import neiro.downloads.UnclearChoice
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga

class UnclearRoundTest {

    private fun series(name: String, vararg files: String) = ExplorerSeries(
        ref = FolderRef("Src", name),
        title = name,
        sourceName = "Src",
        source = SourceState.INSTALLED,
        manga = null,
        status = ExplorerStatus.NONE,
        chapters = files.map { ExplorerChapter(it, null, ExplorerStatus.NONE, bytes = 10) },
    )

    private val files = listOf(series("A", "1", "2", "3"), series("B", "1")).flatMap { one ->
        one.chapters.map { one to it }
    }

    @Test
    fun `the row counts files, series and what is known of their size`() {
        val all = UnclearFiles(files)
        Triple(all.files.size, all.series, all.bytes) shouldBe Triple(4, 2, 40L)
        all.isSizeKnown shouldBe true
        val (series, file) = files.first()
        val some = UnclearFiles(listOf(series to file, series to file.copy(bytes = -1)))
        some.bytes shouldBe 10L
        some.isSizeKnown shouldBe false
    }

    @Test
    fun `undo goes back file by file, over one without chapters, and no further than a delete`() {
        var round = UnclearRound(files)
        round.canUndo shouldBe false
        round = round.answered(UnclearAnswer.MATCHED).skipped().answered(UnclearAnswer.LEFT)
        round.at shouldBe 3
        UnclearAnswer.entries.map(round::count) shouldBe listOf(1, 1, 0)
        round = round.undone()
        round.at shouldBe 2
        round.undone() shouldBe UnclearRound(files)
        round = round.answered(UnclearAnswer.DELETED)
        round.canUndo shouldBe false
        round = round.answered(UnclearAnswer.LEFT)
        round.file shouldBe null
        round.canUndo shouldBe true
        round.undone().canUndo shouldBe false
    }

    @Test
    fun `a series is asked about without the files deleted since`() {
        val round = UnclearRound(files).answered(UnclearAnswer.DELETED).answered(UnclearAnswer.LEFT)
        round.file!!.first.chapters.map { it.file } shouldBe listOf("2", "3")
        round.answered(UnclearAnswer.LEFT).file!!.first.chapters.map { it.file } shouldBe listOf("1")
    }

    private fun choice(name: String, number: String?, before: String? = null) = UnclearChoice(
        manga = Manga.create(),
        chapter = Chapter.create().copy(name = name, number = number?.let(MangaOrdinal::parse)),
        isDownloaded = false,
        before = before?.let { Chapter.create().copy(number = MangaOrdinal.parse(it)) },
    )

    @Test
    fun `a chapter is called what sets it apart - number, place, date, else its name`() {
        fun titles(vararg choices: UnclearChoice, date: (UnclearChoice) -> String?) =
            ChoiceTitle.of(choices.toList(), date)
        titles(choice("Extra", "3"), choice("Extra", "12.5")) { "1/1/26" } shouldBe
            listOf(ChoiceTitle.Number("3"), ChoiceTitle.Number("12.5"))
        titles(choice("Extra", null, "12"), choice("Extra", null, "30")) { "1/1/26" } shouldBe
            listOf(ChoiceTitle.After("12"), ChoiceTitle.After("30"))
        titles(choice("Extra", null, "12"), choice("Extra", null, null)) { it.before?.let { "1/1/26" } ?: "2/1/26" }
            .shouldBe(listOf(ChoiceTitle.Date("1/1/26"), ChoiceTitle.Date("2/1/26")))
        titles(choice("One", "5", "4"), choice("Two", "5", "4")) { "1/1/26" } shouldBe
            listOf(ChoiceTitle.Name("One"), ChoiceTitle.Name("Two"))
        titles(choice("Extra", null)) { null } shouldBe listOf(ChoiceTitle.Name("Extra"))
    }
}
