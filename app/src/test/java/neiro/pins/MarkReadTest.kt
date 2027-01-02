package neiro.pins

import eu.kanade.domain.track.model.AutoTrackState
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import neiro.downloads.KeptRow
import neiro.library.SeriesKey
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import tachiyomi.domain.track.model.Track

/** What marking chapters read brings: in the app, once there is no way back, and on a notification, where there is none. */
@ExtendWith(PinnedApp.Phone::class)
class MarkReadTest {

    /**
     * Chapters 1 to 3 with downloads, the second uploaded by two groups, and an entry on one tracker; the source names
     * the id of another the library is tracked on.
     */
    private suspend fun PinnedApp.prepare(removes: Boolean = true, onMark: AutoTrackState = AutoTrackState.ALWAYS) {
        source(OLD_SOURCE, "Northwind")
        series(OLD, OLD_SOURCE)
        chapter(11, OLD, 1)
        chapter(12, OLD, 2, "Harbour")
        chapter(13, OLD, 2, "Lantern")
        chapter(14, OLD, 3) { copy(lastPageRead = 4) }
        downloaded(OLD_FOLDER, "Chapter 1", "Harbour_Chapter 2", "Lantern_Chapter 2", "Chapter 3")
        now.tracks.upsert(Track(0, OLD, 2, 500, null, "", 0.0, 0.0, 0, 0, 1, 0.0, "", null, null, false))
        data.exec("UPDATE manga SET remote_trackers = '{\"myanimelist\":\"77\"}' WHERE id = ?", OLD)
        now.said.setLibrary(listOf(1L), isTracked = true)
        now.downloading.removeAfterMarkedAsRead.set(removes)
        now.tracking.autoUpdateTrackOnMarkRead.set(onMark)
        now.index.awaitIndex()
    }

    /** Marks chapters in the app and on a notification, each on a phone of its own, for the same outcome. */
    private fun both(
        ids: LongArray = longArrayOf(11, 12),
        before: suspend PinnedApp.() -> Unit = {},
        after: suspend PinnedApp.() -> Unit,
    ) = listOf(true, false).forEach { isInApp ->
        pinned {
            prepare()
            before()
            if (isInApp) now.mark(*ids) { false } else now.tapMarkAsRead(*ids)
            withClue(if (isInApp) "In the app" else "On a notification") { after() }
        }
    }

    @Test
    fun `downloads go, the tracker hears of the last one, and the series gets in line for the other`() = both {
        marks(OLD) shouldBe listOf("1 read", "2 read", "2", "3 p4")
        storage.names(OLD_FOLDER) shouldBe listOf("Lantern_Chapter 2", "Chapter 3")
        now.downloaded(OLD) shouldBe setOf(13L, 14L)
        now.told shouldBe listOf(OLD to 2.0)
        now.auto.isInLine(OLD).first { it } shouldBe true
    }

    @Test
    fun `marked read, the page stays and the chapter's other upload stays unread`() = both(longArrayOf(13, 14)) {
        marks(OLD) shouldBe listOf("1", "2", "2 read", "3 read p4")
    }

    @Test
    fun `marked unread, every upload of the chapter is, from the start, and nobody hears of it`() = pinned {
        prepare()
        data.exec("UPDATE chapter SET user_read = 1, user_last_page_read = 3")
        now.mark(12, read = false) { false }
        marks(OLD) shouldBe listOf("1 read p3", "2", "2", "3 read p3")
        now.told shouldBe emptyList()
        storage.names(OLD_FOLDER).size shouldBe 4
    }

    @Test
    fun `nothing goes and nobody hears of it before there is no way back, or when it is taken`() = pinned {
        prepare()
        now.mark(11, 14) {
            marks(OLD) shouldBe listOf("1 read", "2", "2", "3 read p4")
            storage.names(OLD_FOLDER).size shouldBe 4
            now.told shouldBe emptyList()
            true
        }
        marks(OLD) shouldBe listOf("1", "2", "2", "3 p4")
        storage.names(OLD_FOLDER).size shouldBe 4
        now.told shouldBe emptyList()
        now.auto.isInLine(OLD).first() shouldBe false
    }

    @Test
    fun `killed before there is no way back, the next start does the rest but not the line for trackers`() = pinned {
        prepare()
        val shown = CompletableDeferred<Unit>()
        val screen = runBlocking {
            now.scope.launch {
                now.mark(11, 12) {
                    shown.complete(Unit)
                    awaitCancellation()
                }
            }
        }
        shown.await()
        restart()
        screen.cancelAndJoin()
        now.index.awaitIndex()
        storage.names(OLD_FOLDER).size shouldBe 4
        now.marks.finishLeft()
        marks(OLD) shouldBe listOf("1 read", "2 read", "2", "3 p4")
        storage.names(OLD_FOLDER) shouldBe listOf("Lantern_Chapter 2", "Chapter 3")
        now.told shouldBe listOf(OLD to 2.0)
        now.auto.isInLine(OLD).first() shouldBe false
    }

    @Test
    fun `bookmarked ones and those not on the source keep their downloads`() = both(
        longArrayOf(11, 14),
        before = {
            data.exec("UPDATE chapter SET user_bookmark = 1 WHERE id = 11")
            val _ = now.kept.update(SeriesKey.of(now.manga(OLD))) { mapOf("/c14" to KeptRow(pending = true)) }
        },
    ) {
        marks(OLD) shouldBe listOf("1 read marked", "2", "2", "3 read p4")
        storage.names(OLD_FOLDER).size shouldBe 4
        now.told shouldBe listOf(OLD to 3.0)
    }

    @Test
    fun `without the setting the downloads stay`() = listOf(true, false).forEach { isInApp ->
        pinned {
            prepare(removes = false)
            if (isInApp) now.mark(11) { false } else now.tapMarkAsRead(11)
            storage.names(OLD_FOLDER).size shouldBe 4
            now.told shouldBe listOf(OLD to 1.0)
        }
    }

    @Test
    fun `on a notification no tracker hears of it when it is to be asked for, or never`() =
        listOf(AutoTrackState.ASK, AutoTrackState.NEVER).forEach { onMark ->
            pinned {
                prepare(onMark = onMark)
                now.tapMarkAsRead(11, 12)
                marks(OLD) shouldBe listOf("1 read", "2 read", "2", "3 p4")
                now.told shouldBe emptyList()
                now.auto.isInLine(OLD).first() shouldBe false
                storage.names(OLD_FOLDER) shouldBe listOf("Lantern_Chapter 2", "Chapter 3")
            }
        }

    @Test
    fun `it is written before a download goes, so a phone that stops there forgets nothing`() = both(
        before = {
            storage.deleteFails = {
                runBlocking { data.column("SELECT id FROM chapter WHERE user_read = 1") } shouldBe listOf("11", "12")
                false
            }
        },
    ) {
        storage.names(OLD_FOLDER) shouldBe listOf("Lantern_Chapter 2", "Chapter 3")
    }

    @Test
    fun `a chapter below what the tracker has is not told`() = both(
        longArrayOf(11),
        before = { now.tracks.upsert(Track(0, OLD, 2, 500, null, "", 0.0, 2.0, 0, 0, 1, 0.0, "", null, null, false)) },
    ) {
        now.told shouldBe emptyList()
    }

    @Test
    fun `a download that can't be deleted stays, and is still shown as one`() = both(
        longArrayOf(11),
        before = { storage.deleteFails = { it == "Chapter 1" } },
    ) {
        storage.names(OLD_FOLDER).size shouldBe 4
        now.downloaded(OLD) shouldBe setOf(11L, 12L, 13L, 14L)
    }
}
