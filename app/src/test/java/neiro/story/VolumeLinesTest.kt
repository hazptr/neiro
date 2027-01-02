package neiro.story

import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.ui.manga.ChapterList
import io.kotest.matchers.shouldBe
import mihon.core.common.MangaOrdinal
import neiro.place.SeriesStand
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter

class VolumeLinesTest {

    /** Chapters 1 on, each in one of [volumes], those up to [read] read; "gap" for missing ones. */
    private fun list(
        vararg volumes: String?,
        read: Int = 3,
        fromPlace: Boolean = false,
        open: Boolean = false,
    ): StoryList {
        val rows = volumes.mapIndexed { i, volume ->
            if (volume == "gap") {
                ChapterList.MissingCount("gap", 1)
            } else {
                val number = i + 1
                val chapter = Chapter.create()
                    .copy(
                        id = number.toLong(),
                        number = MangaOrdinal.parse("$number"),
                        read = number <= read,
                        volume = volume?.let(MangaOrdinal::parse),
                    )
                ChapterList.Item(chapter, Download.State.NOT_DOWNLOADED)
            }
        }
        val next = rows.filterIsInstance<ChapterList.Item>().first { !it.chapter.read }.chapter
        return StoryList.of(rows.reversed(), true, SeriesStand(SeriesStand.Kind.MIDDLE, next), fromPlace, open)
    }

    /** The page from the top: a chapter by its number, a volume with a "v". */
    private fun StoryList.told(): String {
        fun List<StoryLine>.told() = map { if (it is StoryLine.Volume) "v${it.number ?: "-"}" else "missing" }
        return (
            lead.told() + items.flatMap {
                when (it) {
                    is ChapterList.Item -> listOf("${it.id}") + after(it.id).told()
                    is ChapterList.MissingCount -> at(it).told()
                }
            }
            ).joinToString(" ")
    }

    @Test
    fun `a volume stands over its chapters, both ways round`() {
        val volumes = arrayOf("1", null, "1", "2", "2", "2", null, null)
        list(*volumes).told() shouldBe "8 7 v2 6 5 4 v1 3 2 1"
        list(*volumes, fromPlace = true, open = true).told() shouldBe "v1 1 2 3 v2 4 5 6 v- 7 8"
    }

    @Test
    fun `under the fold stands the volume that goes on there`() {
        val volumes = arrayOf("1", "1", "1", "2", "2", "2", "2", "2")
        list(*volumes, fromPlace = true).told() shouldBe "v2 4 5 6 7 8"
        list(*volumes, read = 4, fromPlace = true).told() shouldBe "v2 5 6 7 8"
        list(null, null, null, null, "1", "1", "1", fromPlace = true).told() shouldBe "4 v1 5 6 7"
    }

    @Test
    fun `a gap comes before the volume after it`() {
        list("1", "1", "1", "2", "2", "gap", "3", "3", fromPlace = true, open = true).told() shouldBe
            "v1 1 2 3 v2 4 5 missing v3 7 8"
    }

    @Test
    fun `the line passes a volume and breaks at a gap`() {
        val list = list("1", "1", "1", "2", "2", "gap", "3", "3", fromPlace = true, open = true)
        list.lead shouldBe listOf(StoryLine.Volume("1", read = true, readAbove = true))
        list.after(3) shouldBe listOf(StoryLine.Volume("2", read = false, readAbove = true))
        list.readBelow(3) shouldBe false
        list.readAbove(4) shouldBe false
        list("1", "1", "2", "2", read = 0).lead shouldBe listOf(StoryLine.Volume("2", read = false, readAbove = null))
        list("1", "1", "2", "2", read = 0).readAbove(4) shouldBe null
    }

    @Test
    fun `one volume, or nearly one for each chapter, has no lines`() {
        list("1", "1", "1", "1").hasVolumes shouldBe false
        list(null, null, null, null).hasVolumes shouldBe false
        list("1", "2", "3", "4", "5").hasVolumes shouldBe false
    }
}
