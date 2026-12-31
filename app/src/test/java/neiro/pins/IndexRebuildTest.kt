package neiro.pins

import android.util.AtomicFile
import com.hippo.unifile.StoredFile
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.mockk.every
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import tachiyomi.domain.history.model.HistoryUpdate
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Instant

/** The download index built while a folder can't be listed: the downloads folder, a source's or a series'. */
@ExtendWith(PinnedApp.Phone::class)
class IndexRebuildTest {

    private val one = "Chapter 1"
    private val two = "Chapter 2"

    /** Two read chapters with downloads at the old source, and the same at the new one without. */
    private suspend fun PinnedApp.prepare() {
        twoSources()
        (1..2).forEach { number ->
            val chapter = chapter(10L + number, OLD, number) { copy(read = true) }
            now.history.upsertHistory(HistoryUpdate(chapter.id, Instant.fromEpochMilliseconds(1), 1))
            chapter(20L + number, NEW, number)
        }
        downloaded(OLD_FOLDER, one, two)
    }

    /** Runs [block] once the index was built with each folder failing, with an index from before and without. */
    private fun failing(block: suspend PinnedApp.(hadIndex: Boolean) -> Unit) =
        listOf("", "/Northwind (EN)", OLD_FOLDER).forEach {
            for (hadIndex in listOf(true, false)) {
                pinned {
                    prepare()
                    if (hadIndex) now.index.awaitIndex()
                    storage.failList[it] = 100
                    now.index.rebuild()
                    withClue("'$it' failed, with an index before: $hadIndex") {
                        block(hadIndex)
                    }
                }
            }
        }

    @Test
    fun `the first look leaves the index on disk for a start that comes before its end`() = pinned {
        prepare()
        val deletes = AtomicInteger()
        every { anyConstructed<AtomicFile>().delete() } answers { deletes.incrementAndGet() }
        storage.failList[""] = 100
        now.index.awaitIndex()
        storage.failList.clear()
        now.chapterFiles.goOnLooking()
        now.index.awaitIndex()
        now.downloaded(OLD) shouldBe setOf(11L, 12L)
        deletes.get() shouldBe 0
        now.index.rebuild()
        deletes.get() shouldBe 1
    }

    @Test
    fun `the index keeps what it had`() = failing { hadIndex ->
        if (hadIndex) downloads().index shouldBe setOf(one, two)
    }

    @Test
    fun `whose the files are stays as it was known`() = listOf("", "/Northwind (EN)", OLD_FOLDER).forEach { folder ->
        pinned {
            prepare()
            now.downloaded(OLD) shouldBe setOf(11L, 12L)
            suspend fun table() = data.rows("SELECT name, chapter_url FROM neiro_download ORDER BY name", 2)
            val known = table()
            // By its name alone the file could be either's from now on
            chapter(15, OLD, 1)
            storage.failList[folder] = 100
            now.index.rebuild()
            now.downloaded(OLD) shouldBe setOf(11L, 12L)
            restart()
            storage.failList[folder] = 100
            now.index.rebuild()
            table() shouldBe known
            storage.failList.clear()
            now.index.rebuild()
            now.downloaded(OLD) shouldBe setOf(11L, 12L)
            table() shouldBe known
        }
    }

    @Test
    fun `a downloaded chapter the source drops keeps its row, read mark and history`() = failing {
        storage.failList.clear()
        // The second time with the index whole again
        repeat(2) {
            now.refresh(OLD, listOf(now.chapter(11)))
            downloads().rows shouldBe listOf(11, 12)
            now.chapter(12).read shouldBe true
            data.column("SELECT chapter_id FROM history ORDER BY chapter_id") shouldBe listOf("11", "12")
            now.index.rebuild()
        }
        downloads().records shouldBe setOf("/c12")
        now.downloaded(OLD) shouldBe setOf(11L, 12L)
    }

    @Test
    fun `Migrate takes the downloads`() = failing {
        storage.failList.clear()
        now.migrate(OLD, NEW)
        storage.names(NEW_FOLDER).sorted() shouldBe listOf(one, two)
        now.downloaded(NEW) shouldBe setOf(21L, 22L)
        now.manga(OLD).favorite shouldBe false
    }

    @Test
    fun `Migrate says it when the downloads can't be listed either`() = failing {
        storage.failList[OLD_FOLDER] = 100
        now.migrate(OLD, NEW)
        storage.names(OLD_FOLDER).sorted() shouldBe listOf(one, two)
        now.manga(OLD).favorite shouldBe true
        now.messages() shouldBe 1
    }

    @Test
    fun `a series without downloads is migrated without a word`() = failing {
        storage.failList.clear()
        storage.dir(OLD_FOLDER)!!.children.clear()
        now.index.rebuild()
        storage.failList[""] = 100
        now.index.rebuild()
        now.migrate(OLD, NEW)
        now.manga(OLD).favorite shouldBe false
        now.messages() shouldBe 0
    }

    @Test
    fun `what the index had of another downloads folder isn't kept`() = pinned {
        prepare()
        now.index.awaitIndex()
        val _ = storage.mkdirs("/Card")
        every { now.storageManager.getDownloadsDirectory() } returns
            StoredFile(storage, "/Card", "content")
        storage.failList["/Card"] = 100
        now.index.rebuild()
        downloads().index shouldBe null
    }

    @Test
    fun `a folder is listed once, and once more only when it looks empty`() = pinned {
        prepare()
        downloaded("/Northwind (EN)/Lantern Bay", one)
        val _ = storage.mkdirs("/Northwind (EN)/Empty")
        val _ = storage.mkdirs("/Moonrise (EN)")
        storage.listings = 0
        now.index.rebuild()
        // The downloads folder, two sources and three series
        storage.listings shouldBe 6 + 2
    }
}
