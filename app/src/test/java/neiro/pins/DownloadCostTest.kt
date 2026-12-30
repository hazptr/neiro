package neiro.pins

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfSystemProperty
import org.junit.jupiter.api.extension.ExtendWith
import kotlin.time.Duration
import kotlin.time.DurationUnit
import kotlin.time.measureTime

/** What the files of series cost: listings of folders, which take long on Android, and time. */
@ExtendWith(PinnedApp.Phone::class)
class DownloadCostTest {

    /** [count] series with [chapters] chapters each, all downloaded; the chapter n of the series s is s * 1000 + n. */
    private suspend fun PinnedApp.library(count: Int, chapters: Int) {
        source(OLD_SOURCE, "Northwind")
        (1L..count).forEach { series(it, OLD_SOURCE, title = "Series $it") }
        data.db.transaction {
            (1L..count).forEach { series ->
                (1..chapters).forEach {
                    data.exec(
                        """
                        INSERT INTO chapter(id, manga_id, remote_url, remote_name, remote_number, remote_scanlators,
                            remote_order, remote_memo, remote_content_access, remote_stats, remote_has_music, user_read,
                            user_bookmark, user_last_page_read, state_date_fetch)
                        VALUES (?, ?, ?, ?, ?, '[]', ?, CAST('{}' AS BLOB), 0, '{}', 0, 0, 0, 0, 0)
                        """.trimIndent(),
                        series * 1000 + it,
                        series,
                        "/c${series * 1000 + it}",
                        "Chapter $it",
                        "$it",
                        it.toLong(),
                    )
                }
            }
        }
        (1L..count).forEach {
            downloaded("/Northwind (EN)/Series $it", *(1..chapters).map { n -> "Chapter $n" }.toTypedArray())
        }
    }

    private suspend fun PinnedApp.listings(act: suspend () -> Unit): Int {
        storage.listings = 0
        act()
        return storage.listings
    }

    @Test
    fun `a start lists each folder once, and a download looks for its own`() = pinned {
        library(3, 20)
        listings { now.index.awaitIndex() } shouldBe 5
        listings { now.downloaded(1).size shouldBe 20 } shouldBe 0
        chapter(1021, 1, 21)
        listings { now.download(1021) } shouldBe 2
        now.downloaded(1).size shouldBe 21
        storage.names("/Northwind (EN)/Series 1").last() shouldBe "Chapter 21"
    }

    private suspend fun median(act: suspend () -> Unit): Duration = List(15) { measureTime { act() } }.sorted()[7]

    private val Duration.ms get() = toString(DurationUnit.MILLISECONDS, 2)

    @Test
    @EnabledIfSystemProperty(named = "neiro.proof", matches = ".+")
    fun `how long it takes`() {
        pinned {
            library(1500, 7)
            println("start, with the first look at 10,500 files: ${measureTime { now.index.awaitIndex() }.ms}")
            // The look goes on after the listings are there
            println("the rest of it: ${measureTime { now.chapterFiles.lookAtAll() }.ms}")
            data.rows("SELECT COUNT(*) FROM neiro_download WHERE chapter_url IS NOT NULL").single() shouldBe
                listOf("10500")
            println("another look: ${median { now.chapterFiles.lookAtAll() }.ms}")
            println("again: ${median { now.index.rebuild() }.ms}")
            val all = (1L..1500).map { now.manga(it) }
            println(
                "badges of 1,500 series: ${median {
                    now.downloads.getDownloadCounts(all).values.sum() shouldBe 10_500
                }.ms}",
            )
        }
        pinned {
            library(1, 900)
            now.index.awaitIndex()
            val manga = now.manga(1)
            val chapters = now.chaptersOf(1)
            println(
                "a series of 900: ${median {
                    now.downloads.getDownloadedChapterIds(chapters, manga).size shouldBe 900
                }.ms}",
            )
            (901L..930).forEach { chapter(1000 + it, 1, it.toInt()) }
            println("one download: ${(1901L..1930).map { measureTime { now.download(it) } }.sorted()[15].ms}")
            println("delete 1: ${(1001L..1015).map { measureTime { now.deleteFromSeries(1, it) } }.sorted()[7].ms}")
            println("delete 500: ${measureTime { now.deleteFromSeries(1, *(1101L..1600).toList().toLongArray()) }.ms}")
        }
    }
}
