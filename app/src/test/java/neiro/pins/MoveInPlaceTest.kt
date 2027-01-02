package neiro.pins

import eu.kanade.tachiyomi.data.download.model.Download
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.first
import neiro.details.sourceTitle
import neiro.downloads.HiddenRow
import neiro.downloads.KeptRow
import neiro.library.SeriesKey
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith

/** A source migrator that gives a series' row another source and url: what follows, what stays, what is told. */
@ExtendWith(PinnedApp.Phone::class)
class MoveInPlaceTest {

    private val there = "/there"

    private suspend fun PinnedApp.prepare() {
        source(OLD_SOURCE, "Northwind")
        source(NEW_SOURCE, "Moonrise")
        series(OLD, OLD_SOURCE)
        (1..3).forEach { chapter(10L + it, OLD, it) }
        downloaded(OLD_FOLDER, "Chapter 1", "Chapter 2")
        now.index.awaitIndex()
    }

    private suspend fun PinnedApp.move(to: Long = NEW_SOURCE) = now.sourceMigrates(listOf(OLD), to, there)

    @Test
    fun `everything the row has stays or follows, only the ids its source lacked are asked for again`() = pinned {
        prepare()
        fill(OLD)
        val had = belongings(OLD)
        move()
        now.manga(OLD).let { it.source to it.url } shouldBe (NEW_SOURCE to there)
        lost(had, OLD) shouldBe setOf("no ids there")
        restart()
        now.auto.dropStrays()
        lost(had, OLD) shouldBe setOf("no ids there")
    }

    @Test
    fun `at a new url of the same source its missing ids stay known`() = pinned {
        prepare()
        fill(OLD)
        val had = belongings(OLD)
        move(OLD_SOURCE)
        lost(had, OLD) shouldBe emptySet()
        now.downloaded(OLD) shouldBe setOf(11L, 12L)
        now.messages() shouldBe 0
    }

    @Test
    fun `nothing is left under the old source and url`() = pinned {
        prepare()
        fill(OLD)
        val _ = now.kept.update(SeriesKey(OLD_SOURCE, "/$OLD")) { mapOf("/c12" to KeptRow()) }
        move()
        listOf("neiro_series_setting", "neiro_kept_chapter", "neiro_read_series").forEach { table ->
            data.column("SELECT DISTINCT url FROM $table") shouldBe listOf(there)
        }
    }

    @Test
    fun `what the app reads from memory knows the new place`() = pinned {
        prepare()
        fill(OLD)
        val records = mapOf("/c12" to KeptRow(origin = "Lantern"), "/gone" to KeptRow(hidden = HiddenRow("Chapter 9")))
        val _ = now.kept.update(SeriesKey(OLD_SOURCE, "/$OLD")) { records }
        // Both copies read once before
        val key = SeriesKey(NEW_SOURCE, there)
        now.settings.get(key, "uploads_mode") shouldBe null
        now.kept.shown(now.manga(OLD)).keys shouldBe setOf("/c12")
        move()
        SETTINGS.forEach { (name, value) -> now.settings.get(key, name) shouldBe value }
        now.kept.shown(now.manga(OLD)) shouldBe records.filterKeys { it == "/c12" }
        now.kept.of(key) shouldBe records
    }

    @Test
    fun `two series can swap their urls, each with its own settings and records`() = pinned {
        prepare()
        series(NEW, OLD_SOURCE, title = "Lantern Bay")
        listOf(OLD, NEW).forEach { id ->
            val key = SeriesKey(OLD_SOURCE, "/$id")
            now.settings.setNow(key, "home_hidden", "of $id")
            val _ = now.kept.update(key) { mapOf("/of$id" to KeptRow()) }
        }
        now.migrators.move(OLD_SOURCE, mapOf(OLD to "/$NEW", NEW to "/$OLD"))
        now.settings.flush()
        listOf(OLD, NEW).forEach { id ->
            val key = SeriesKey.of(now.manga(id))
            now.settings.get(key, "home_hidden") shouldBe "of $id"
            now.kept.of(key).keys shouldBe setOf("/of$id")
        }
    }

    // What nobody tells

    @Test
    fun `the downloads stay in the old source's folder and today aren't found any more, which is said`() = pinned {
        prepare()
        move()
        storage.names("") shouldBe listOf("Northwind (EN)")
        storage.names(OLD_FOLDER) shouldBe listOf("Chapter 1", "Chapter 2")
        now.downloaded(OLD) shouldBe emptySet()
        now.messages() shouldBe 1
        now.index.rebuild()
        now.downloaded(OLD) shouldBe emptySet()
    }

    @Test
    fun `the queue goes on from the new source, in its order, a failed one still failed`() = pinned {
        prepare()
        series(NEW, OLD_SOURCE, title = "Lantern Bay")
        chapter(21, NEW, 1)
        now.queue(13, 21, 12)
        now.downloads.queueState.value.last().status = Download.State.ERROR
        move()
        // Restored in the background after a start
        suspend fun queued() = now.downloads.queueState.first { it.isNotEmpty() }
            .map { listOf(it.chapter.id, it.source.id, it.manga.source, it.manga.url) }
        val moved = listOf(
            listOf(13L, NEW_SOURCE, NEW_SOURCE, there),
            listOf(21L, OLD_SOURCE, OLD_SOURCE, "/$NEW"),
            listOf(12L, NEW_SOURCE, NEW_SOURCE, there),
        )
        queued() shouldBe moved
        now.downloads.queueState.value.last().status shouldBe Download.State.ERROR
        restart()
        queued() shouldBe moved
    }

    @Test
    fun `the queue goes on under the title the new source gives`() = pinned {
        prepare()
        now.library.updateMangaTitles.set(true)
        now.queue(13)
        now.sourceMigrates(listOf(OLD), NEW_SOURCE, there, title = "Lantern Bay")
        now.manga(OLD).sourceTitle shouldBe "Lantern Bay"
        now.downloads.queueState.value.map { it.source.id to it.manga.sourceTitle } shouldBe
            listOf(NEW_SOURCE to "Lantern Bay")
    }

    @Test
    fun `a chapter that has just finished isn't queued again`() = pinned {
        prepare()
        now.queue(12, 13)
        val done = now.downloads.queueState.value.first().apply { status = Download.State.DOWNLOADED }
        move()
        // Its own job takes that one out
        now.downloads.queueState.value.map { it === done } shouldBe listOf(true, false)
    }

    @Test
    fun `what waits to be deleted is deleted in the old source's folder, after a restart too`() {
        listOf(false, true).forEach { restarts ->
            pinned {
                prepare()
                now.downloads.enqueueChaptersToDelete(listOf(now.chapter(11)), now.manga(OLD))
                move()
                if (restarts) restart()
                now.index.awaitIndex()
                now.downloads.deletePendingChapters()
                storage.names(OLD_FOLDER) shouldBe listOf("Chapter 2")
            }
        }
    }

    @Test
    fun `Manage downloads today lists the folder left behind without its series`() = pinned {
        prepare()
        move()
        val left = now.explorer.load(emptySet()).single()
        left.manga shouldBe null
        left.sourceName shouldBe "Northwind"
        left.chapters.map { it.chapter } shouldBe listOf(null, null)
    }

    @Test
    fun `the chapters keep their ids and marks`() = pinned {
        prepare()
        data.exec("UPDATE chapter SET user_read = 1, user_last_page_read = 2 WHERE id = 12")
        move()
        now.chaptersOf(OLD).map { it.id }.toSet() shouldBe setOf(11L, 12L, 13L)
        marks(OLD) shouldBe listOf("1", "2 read p2", "3")
    }
}
