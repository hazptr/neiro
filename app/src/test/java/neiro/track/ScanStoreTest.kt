package neiro.track

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import neiro.db.TestDatabase
import neiro.details.Edit
import neiro.details.SeriesEdits
import neiro.track.OnTracker.MISSING
import neiro.track.OnTracker.READY
import neiro.track.OnTracker.TRACKED
import neiro.track.ScanStep.IDS
import neiro.track.ScanStep.SOURCE
import neiro.track.ScanStep.TITLE
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.MangaStatus
import kotlin.time.Duration.Companion.days

/** What a scan keeps, over the app's own tables. */
class ScanStoreTest {

    private val base = TestDatabase()
    private val store = ScanStore(base.db, base.edits)

    @AfterEach
    fun tearDown() = base.close()

    private suspend fun has(ids: Iterable<Long>) = base.db.transaction {
        ids.forEach { base.manga(it, favorite = true) }
    }

    private suspend fun begin(series: List<Pair<Long, ScanStep?>>, goesOn: Boolean) = store.begin(
        series.map { (id, step) -> ScanStore.Start(id, step, NotTracked.REMOVED.takeIf { step == null }) },
        goesOn,
    )

    private suspend fun link(id: Long, tracker: Long = 2, remoteId: Long = 5) = base.exec(
        """
        INSERT INTO manga_track(manga_id, tracker_id, remote_id, remote_url, title, last_read_chapter,
            total_chapters, last_read_volume, total_volumes, status, score, private) VALUES (?, ?, ?, '', '', 0, 0, 0, 0, 0, 0, 0)
        """,
        id,
        tracker,
        remoteId,
    )

    private fun made(remoteId: Long = 5, tracker: Long = 2, isNew: Boolean = true) =
        ScanStore.Made(tracker, remoteId, Basis.SOURCE, account = 77, added = ADDED.takeIf { isNew })

    private suspend fun tracked(now: Long = NOW) = store.results(now).tracked.map { it.series.id }

    @Test
    fun `a series goes from step to step in its order, and one put off comes last`() = runBlocking<Unit> {
        has(1L..4L)
        begin(listOf(3L to IDS, 1L to IDS, 2L to SOURCE, 4L to null), goesOn = false)
        store.open(IDS) shouldContainExactly listOf(3, 1)
        store.openAtSource() shouldBe mapOf(1L to listOf(2L))
        store.later(3, NotTracked.TRACKER_UNREACHED, 1)
        store.open(IDS) shouldContainExactly listOf(1, 3)
        store.toStep(1, TITLE)
        store.settle(1, ScanResult.NOT_TRACKED, NotTracked.NO_MATCH)
        // Once settled nothing moves it
        store.toStep(1, TITLE)
        store.open(TITLE).shouldBeEmpty()
        store.standing().associate { it.mangaId to it.result } shouldBe
            mapOf(1L to ScanResult.NOT_TRACKED, 2L to null, 3L to null)
        store.results(NOW).notTracked.map { it.series.id to it.reason } shouldContainExactly
            listOf(1L to NotTracked.NO_MATCH, 4L to NotTracked.REMOVED)
    }

    @Test
    fun `those whose source failed are asked last the next time, the one that failed longest ago first`() =
        runBlocking<Unit> {
            has(1L..4L)
            val all = (1L..4L).map { it to SOURCE }
            begin(all, goesOn = false)
            store.sourceFailed(2, 20)
            store.sourceFailed(1, 30)
            begin(all, goesOn = false)
            store.openAtSource().values.single() shouldContainExactly listOf(3, 4, 2, 1)
            store.hasSourceFailed(1, since = 30) shouldBe true
            store.hasSourceFailed(2, since = 30) shouldBe false
        }

    @Test
    fun `one that goes on keeps what it tracked, a new one starts over`() = runBlocking<Unit> {
        has(1L..3L)
        begin(listOf(1L to IDS, 2L to IDS, 3L to IDS), goesOn = false)
        store.settle(1, ScanResult.TRACKED)
        store.settle(2, ScanResult.READY)
        begin(listOf(3L to IDS), goesOn = true)
        store.standing().associate { it.mangaId to it.result } shouldBe mapOf(1L to ScanResult.TRACKED, 3L to null)
        begin(listOf(3L to IDS), goesOn = false)
        store.standing().map { it.mangaId } shouldContainExactly listOf(3L)
        // Stopped, nothing is left of it
        store.dropOpen()
        store.hasAny() shouldBe false
    }

    @Test
    fun `a tracked series is shown while its link is that one, with where it isn't`() = runBlocking<Unit> {
        has(1L..3L)
        begin(listOf(1L to IDS), goesOn = false)
        store.add(1, made(), NOW)
        store.found(1, mapOf(3L to MISSING, 1L to READY), NOW)
        // Not a series the scan isn't at
        store.found(2, mapOf(1L to READY), NOW)
        tracked().shouldBeEmpty()
        link(1)
        store.results(NOW).tracked.single().trackers shouldBe mapOf(2L to TRACKED, 3L to MISSING)
        store.results(NOW).ready.map { it.series.id to it.trackerIds } shouldContainExactly listOf(1L to listOf(1L))

        base.exec("UPDATE manga_track SET remote_id = 6")
        tracked().shouldBeEmpty()
        base.exec("UPDATE manga_track SET remote_id = 5")
        base.exec("UPDATE manga SET user_favorite_at = NULL WHERE id = 1")
        tracked().shouldBeEmpty()
        store.results(NOW).ready.shouldBeEmpty()
        store.standing().single().isReady shouldBe false
    }

    @Test
    fun `one the user tracked himself since is no more to do`() = runBlocking<Unit> {
        has(1L..3L)
        begin(listOf(1L to TITLE, 2L to IDS, 3L to IDS), goesOn = false)
        base.exec("INSERT INTO neiro_title_match(manga_id, name, matches, at) VALUES (1, 'n', '[$MATCH]', 1)")
        store.settle(1, ScanResult.CHECK)
        store.settle(2, ScanResult.NOT_TRACKED, NotTracked.REFUSED, trackerId = 2, words = "No")
        store.settle(3, ScanResult.NOT_TRACKED, NotTracked.NO_LINKS)
        val before = store.results(NOW)
        before.toCheck.map { it.match.title } shouldContainExactly listOf("Harbour")
        before.notTracked.map { Triple(it.series.id, it.trackerId, it.words) } shouldContainExactly
            listOf(Triple(2L, 2L, "No"), Triple(3L, null, null))

        (1L..3L).forEach { link(it) }
        val after = store.results(NOW)
        (after.toCheck + after.notTracked).shouldBeEmpty()
        store.standing().first { it.mangaId == 1L }.result shouldBe ScanResult.NOTHING
    }

    @Test
    fun `what was tracked is kept for 30 days, and the latest 500`() = runBlocking<Unit> {
        has(1L..502L)
        base.db.transaction { (1L..502L).forEach { link(it) } }
        store.add(1, made(), NOW - 31.days.inWholeMilliseconds)
        tracked().shouldBeEmpty()
        (2L..502L).forEach { store.add(it, made(), NOW + it) }
        base.column("SELECT count(*) FROM neiro_scan_tracker").single() shouldBe "500"
        tracked(NOW + 1000).let { it.first() to it.last() } shouldBe (502L to 3L)
        tracked(NOW + 40.days.inWholeMilliseconds).shouldBeEmpty()
    }

    @Test
    fun `undone it is taken off, and how it was put there is known until then`() = runBlocking<Unit> {
        has(1L..1L)
        link(1)
        store.add(1, made(isNew = false), NOW)
        store.made(1) shouldContainExactly listOf(made(isNew = false))
        store.add(1, made(), NOW)
        store.made(1) shouldContainExactly listOf(made())
        store.isTracked(1, since = NOW) shouldBe true
        store.isTracked(1, since = NOW + 1) shouldBe false
        store.undone(1)
        store.made(1).shouldBeEmpty()
        store.results(NOW).notTracked.shouldBeEmpty()
        base.exec("DELETE FROM manga_track")
        store.results(NOW).notTracked.single().reason shouldBe NotTracked.REMOVED
        store.standing().shouldBeEmpty()
    }

    @Test
    fun `another look begins where it failed, and only at what it didn't get tracked`() = runBlocking<Unit> {
        has(1L..3L)
        begin((1L..3L).map { it to IDS }, goesOn = false)
        store.settle(1, ScanResult.NOT_TRACKED, NotTracked.SOURCE_UNREACHED)
        store.settle(2, ScanResult.NOT_TRACKED, NotTracked.REFUSED, trackerId = 2, words = "No")
        store.settle(3, ScanResult.TRACKED)
        (1L..3L).forEach { store.reopen(it) }
        store.open(SOURCE) shouldContainExactly listOf(1)
        store.open(IDS) shouldContainExactly listOf(2)
        store.results(NOW).notTracked.shouldBeEmpty()
    }

    @Test
    fun `what a scan left to the user is his to track, on the trackers it named`() = runBlocking<Unit> {
        has(1L..3L)
        begin(listOf(1L to IDS, 2L to IDS), goesOn = false)
        store.isLeftToUser(1, 1) shouldBe false
        store.found(1, mapOf(1L to READY), NOW)
        store.settle(1, ScanResult.TRACKED)
        store.settle(2, ScanResult.CHECK)
        store.isLeftToUser(1, 1) shouldBe true
        store.isLeftToUser(1, 2) shouldBe false
        store.isLeftToUser(2, 2) shouldBe true
        store.isLeftToUser(3, 2) shouldBe false
        // Not what he said it is
        store.noneOf(1)
        store.noneOf(2)
        store.results(NOW).notTracked.map { it.series.id to it.reason } shouldContainExactly
            listOf(2L to NotTracked.NO_MATCH)
    }

    @Test
    fun `a series tried too often keeps its own reason`() = runBlocking<Unit> {
        has(1L..3L)
        link(3)
        begin((1L..3L).map { it to IDS }, goesOn = false)
        store.later(1, NotTracked.TRACKER_UNREACHED, 4)
        store.add(3, made(), NOW)
        store.giveUp(since = NOW, NotTracked.MANGABAKA_UNREACHED, null)
        store.hasOpen() shouldBe false
        store.results(NOW).notTracked.map { Triple(it.series.id, it.reason, it.trackerId) } shouldContainExactly listOf(
            Triple(2L, NotTracked.MANGABAKA_UNREACHED, null),
            Triple(1L, NotTracked.TRACKER_UNREACHED, 4L),
        )
        store.standing().first { it.mangaId == 3L }.result shouldBe ScanResult.TRACKED
    }

    @Test
    fun `how far he is goes by the chapters, whoever they are by`() = runBlocking<Unit> {
        has(1L..5L)
        suspend fun chapter(id: Long, mangaId: Long, number: String, isRead: Boolean) {
            base.chapter(id, mangaId)
            base.exec(
                "UPDATE chapter SET remote_number = ?, user_read = ? WHERE id = ?",
                number,
                if (isRead) 1 else 0,
                id,
            )
        }
        chapter(1, 1, "1", isRead = false)
        // The second of it is by others, and he left out the third
        listOf("1" to true, "2" to false, "2" to true, "3" to false, "4" to true)
            .forEachIndexed { at, (number, isRead) -> chapter(10L + at, 2, number, isRead) }
        listOf(3L, 4L).forEach { chapter(it * 100, it, "7.5", isRead = true) }
        base.exec("UPDATE manga SET remote_status = ? WHERE id = 3", MangaStatus.Completed.code)
        store.readTo((1L..5L).toList()) shouldBe mapOf(
            1L to ReadTo.Nothing,
            2L to ReadTo.Chapter(2.0),
            3L to ReadTo.End,
            4L to ReadTo.Chapter(7.5),
            5L to ReadTo.Nothing,
        )
    }

    @Test
    fun `he has read to the end of one he says is completed`() = runBlocking<Unit> {
        has(1L..2L)
        listOf(1L, 2L).forEach {
            base.chapter(it, it)
            base.exec("UPDATE manga SET remote_memo = CAST('{}' AS BLOB), remote_status = ? WHERE id = ?", it, it)
            base.exec("UPDATE chapter SET remote_number = '7', user_read = 1 WHERE id = ?", it)
        }
        base.edits.change(1) { SeriesEdits(status = Edit(MangaStatus.Completed)) }
        base.edits.change(2) { SeriesEdits(status = Edit(MangaStatus.Ongoing)) }
        store.readTo(listOf(1, 2)) shouldBe mapOf(1L to ReadTo.End, 2L to ReadTo.Chapter(7.0))
    }

    @Test
    fun `stopped as one is found it isn't ready`() = runBlocking<Unit> {
        has(1L..2L)
        begin(listOf(1L to IDS, 2L to IDS), goesOn = false)
        store.found(1, mapOf(2L to READY), NOW)
        store.settle(1, ScanResult.READY)
        // Between the two
        store.found(2, mapOf(2L to READY), NOW)
        store.dropOpen()
        store.settle(2, ScanResult.READY, NotTracked.REMOVED)
        store.results(NOW).ready.map { it.series.id } shouldContainExactly listOf(1L)
    }

    @Test
    fun `it goes with its series`() = runBlocking<Unit> {
        has(1L..1L)
        begin(listOf(1L to IDS), goesOn = false)
        store.add(1, made(), NOW)
        base.exec("DELETE FROM manga WHERE id = 1")
        store.hasOpen() shouldBe false
        store.made(1).shouldBeEmpty()
    }

    private companion object {
        val NOW = 100.days.inWholeMilliseconds
        val ADDED = Added(7.5, status = 1, chapter = 7, score = 0.0, isPrivate = true, started = 1, finished = 2)
        const val MATCH = """{"title":"Harbour","type":"manga","year":2019,"cover":"","ids":{}}"""
    }
}
