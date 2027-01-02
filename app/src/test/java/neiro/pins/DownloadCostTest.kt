package neiro.pins

import eu.kanade.tachiyomi.data.backup.models.BackupChapter
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import io.kotest.matchers.shouldBe
import neiro.downloads.ChapterAddress
import neiro.downloads.DownloadIndex
import neiro.downloads.FileEntry
import neiro.downloads.KeptChapterBackup
import neiro.downloads.Known
import neiro.library.SeriesKey
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.condition.EnabledIfSystemProperty
import org.junit.jupiter.api.extension.ExtendWith
import tachiyomi.domain.manga.model.Manga
import kotlin.time.Duration
import kotlin.time.DurationUnit
import kotlin.time.measureTime

/** [manga] as Mihon's backup has it, with its chapters. */
internal suspend fun PinnedApp.backedUp(manga: Manga) = BackupManga(
    source = manga.source,
    url = manga.url,
    chapters = now.chaptersOf(manga.id).map { BackupChapter(url = it.url, name = it.name, scanlators = it.scanlators) },
)

/** What the files of series cost: listings of folders, which take long on Android, and time. */
@ExtendWith(PinnedApp.Phone::class)
class DownloadCostTest {

    /**
     * [count] series with [chapters] chapters each, the first [stored] downloaded, and one file nobody has when
     * [isStrayed]; with them [browsed] series that were only looked at. The chapter n of the series s is s * 10000 + n.
     */
    private suspend fun PinnedApp.library(
        count: Int,
        chapters: Int,
        stored: Int = chapters,
        browsed: Int = 0,
        isStrayed: Boolean = false,
    ) {
        source(OLD_SOURCE, "Northwind")
        data.db.transaction {
            (1L..count).forEach { series(it, OLD_SOURCE, title = "Series $it") }
            (1L..browsed).forEach { series(BROWSED + it, OLD_SOURCE, title = "Looked at $it") }
            data.exec("UPDATE manga SET user_favorite_at = NULL WHERE id > ?", BROWSED)
            (1L..count).forEach { series ->
                (1..chapters).forEach {
                    data.exec(
                        """
                        INSERT INTO chapter(id, manga_id, remote_url, remote_name, remote_number, remote_scanlators,
                            remote_order, remote_memo, remote_content_access, remote_stats, remote_has_music, user_read,
                            user_bookmark, user_last_page_read, state_date_fetch)
                        VALUES (?, ?, ?, ?, ?, '["Harbour"]', ?, CAST('{}' AS BLOB), 0, '{}', 0, 0, 0, 0, 0)
                        """.trimIndent(),
                        series * 10_000 + it,
                        series,
                        "/c${series * 10_000 + it}",
                        "Chapter $it",
                        "$it",
                        it.toLong(),
                    )
                }
            }
        }
        val stray = listOf("Notes").filter { isStrayed }
        (1L..count).forEach {
            val files = (1..stored).map { n -> "Harbour_Chapter $n" } + stray
            downloaded("/Northwind (EN)/Series $it", *files.toTypedArray())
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
        chapter(10_021, 1, 21)
        // Its own once more for how many pages it has, which its ComicInfo says
        listings { now.download(10_021) } shouldBe 4
        now.downloaded(1).size shouldBe 21
        storage.names("/Northwind (EN)/Series 1").last() shouldBe "Chapter 21"
    }

    /** The best of some, as other work on the machine only adds. */
    private suspend fun best(times: Int = 15, act: suspend () -> Unit): Duration =
        List(times) { measureTime { act() } }.min()

    private val Duration.ms get() = toString(DurationUnit.MILLISECONDS, 1)

    @Test
    @EnabledIfSystemProperty(named = "neiro.proof", matches = ".+")
    @Timeout(900)
    fun `how long a library takes`() = listOf(7, 100).forEach { chapters ->
        pinned {
            library(1500, chapters, stored = 7, browsed = 10_000, isStrayed = true)
            val what = "COST $chapters chapters a series:"
            println("$what start until lists show ${measureTime { now.index.awaitIndex() }.ms}")
            println("$what the look after it ${measureTime { now.chapterFiles.lookAtAll() }.ms}")
            println("$what later rebuild ${best { now.index.rebuild() }.ms}")
            val all = (1L..1500).map { now.manga(it) }
            val made = all.map { backedUp(it) }
            println("$what badges ${best { now.downloads.getDownloadCounts(all).values.sum() shouldBe 12_000 }.ms}")
            // As the backup takes them
            val parts = all.chunked(100).zip(made.chunked(100))
            println(
                "$what backup ${best {
                    parts.forEach { (some, theirs) -> KeptChapterBackup.fill(some, theirs) }
                }.ms}",
            )
            restart()
            now.index.awaitIndex()
            println("$what rebuild after a restart ${measureTime { now.index.rebuild() }.ms}")
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "neiro.proof", matches = ".+")
    @Timeout(900)
    fun `how long a refresh takes that renames 400`() = listOf(0, 10_000).forEach { browsed ->
        val times = List(8) {
            var time = Duration.ZERO
            pinned {
                library(1, 400, browsed = browsed)
                now.index.awaitIndex()
                now.index.rebuild()
                val list = now.chaptersOf(1).map { it.copy(name = it.name + " - New") }
                time = measureTime { now.refresh(1, list) }
                storage.names("/Northwind (EN)/Series 1").count { it.endsWith("New") } shouldBe 400
            }
            time
        }
        println("COST refresh renames 400, $browsed browsed: ${times.min().ms}")
    }

    @Test
    @EnabledIfSystemProperty(named = "neiro.proof", matches = ".+")
    @Timeout(900)
    fun `how long downloads and deletes take`() = pinned {
        library(1, 900, browsed = 10_000)
        now.index.awaitIndex()
        now.index.rebuild()
        val manga = now.manga(1)
        val chapters = now.chaptersOf(1)
        println(
            "COST a series of 900 ${best {
                now.downloads.getDownloadedChapterIds(chapters, manga).size shouldBe 900
            }.ms}",
        )
        (901L..930).forEach { chapter(10_000 + it, 1, it.toInt()) }
        println("COST one download ${(10_901L..10_930).map { measureTime { now.download(it) } }.min().ms}")
        println("COST delete 1 ${(10_001L..10_015).map { measureTime { now.deleteFromSeries(1, it) } }.min().ms}")
        println(
            "COST delete 500 ${measureTime {
                now.deleteFromSeries(1, *(10_101L..10_600).toList().toLongArray())
            }.ms}",
        )
    }

    /** What stays in use after some rounds of the collector, in KB. */
    private fun used(): Long {
        repeat(4) { System.gc() }
        return Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() } / 1024
    }

    @Test
    @EnabledIfSystemProperty(named = "neiro.proof", matches = ".+")
    @Timeout(900)
    fun `what the entries of 200,000 files take`() = listOf(true, false).forEach { areNamedAlike ->
        pinned {
            val filler = DownloadIndex(data.db)
            val series = (10_000..14_999).map { "a-series-of-some-length-$it" }
            series.forEach { slug ->
                val name = if (areNamedAlike) "A Title of its Own Here" else "A Title of ${slug.takeLast(5)} Alone"
                filler.fill(
                    "northwind (en)/$slug",
                    (1..40).map {
                        val chapter = ChapterAddress(OLD_SOURCE, "/manga/$slug", "/chapter/$slug/chapter-$it-1234567")
                        FileEntry("Harbour Scans_Vol. 3 Chapter $it - $name", chapter, Known.NAME)
                    },
                )
            }
            val before = used()
            val index = DownloadIndex(data.db)
            val what = "MEMORY names alike $areNamedAlike:"
            println("$what load ${measureTime { index.load() }.ms}, ${used() - before} KB")
            series.forEach { slug ->
                val key = SeriesKey(OLD_SOURCE, "/manga/$slug")
                index.folder("northwind (en)/$slug").count(setOf("x"), key) shouldBe 1
            }
            println("$what after the badges ${used() - before} KB, ${filler.hashCode()} ${index.hashCode()}")
        }
    }

    private companion object {
        const val BROWSED = 1_000_000L
    }
}
