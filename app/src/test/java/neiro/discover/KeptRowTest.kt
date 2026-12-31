package neiro.discover

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import neiro.db.TestDatabase
import neiro.home.HomeContent
import neiro.home.NotStarted
import neiro.series.FakeSharedPreferences
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.core.common.preference.Preference
import tachiyomi.domain.manga.model.Manga
import kotlin.time.Duration.Companion.seconds

class KeptRowTest {

    private val test = TestDatabase()
    private val preferences = AndroidPreferenceStore(FakeSharedPreferences())
    private val notInterested = NotInterested(preferences)
    private val gates = MutableStateFlow(gates())
    private val gone = HashSet<String>()
    private val takenOff = HashSet<Long>()
    private var now = 1_000L

    private fun gates(
        hidden: Set<Long> = emptySet(),
        locked: Set<Long> = hidden,
        adult: Set<Long> = emptySet(),
        showAdult: Boolean = false,
    ) = KeptRow.Gates(hidden, DiscoverGates(locked, adult, showAdult))

    private fun kept() = KeptRow(
        db = test.db,
        database = test.database,
        edits = test.edits,
        preferenceStore = preferences,
        notInterested = notInterested,
        gates = gates,
        extensionOf = { "extension.$it" },
        isUsable = { _, extension -> extension !in gone },
        isHidden = { it.id in takenOff },
        now = { now },
    )

    @AfterEach
    fun close() = test.close()

    private suspend fun manga(id: Long, favorite: Boolean = false, source: Long = 1): Manga {
        test.manga(id, source = source, favorite = favorite)
        val _ = test.exec("UPDATE manga SET remote_title = ?, remote_memo = x'7b7d' WHERE id = ?", "Series $id", id)
        return Manga.create().copy(id = id, source = source, url = "/m/$id", title = "Series $id")
    }

    private fun like(entries: List<Manga>, reasons: List<Manga>) =
        TryNext.of(entries.first(), TryNextSeries.Reason.Like(Suggestion(entries, reasons)))

    /**
     * Suggestions 1 (also on source 3 as 11) for the read 91 and 92, and 2 for 91; the user's own 3, not started, and
     * 4, stopped at 7.5.
     */
    private suspend fun keepRow() {
        val read = listOf(manga(91, favorite = true, source = 9), manga(92, favorite = true, source = 9))
        val row = listOf(
            like(listOf(manga(1, source = 2), manga(11, source = 3)), read),
            like(listOf(manga(2)), read.take(1)),
            TryNext.of(manga(3, favorite = true), TryNextSeries.Reason.NotStarted(41)),
            TryNext.of(manga(4, favorite = true), TryNextSeries.Reason.Stopped(7.5)),
        )
        listOf(91L, 92L, 4L).forEach { read(it, at = 500) }
        kept().keep(DAY, row)
    }

    private suspend fun read(id: Long, at: Long) {
        test.chapter(id * 10, id)
        val _ = test.exec("UPDATE chapter SET user_read = 1 WHERE id = ?", id * 10)
        val _ = test.exec(
            "INSERT INTO history(manga_id, chapter_id, read_at, read_duration) VALUES (?, ?, ?, 0)",
            id,
            id * 10,
            at,
        )
    }

    /** The kept row as a newly started app reads it. */
    private suspend fun ids(day: Long = DAY) = kept().read(day)?.map { it.mangaId }

    @Test
    fun `it is there after a start, in its order and with its reasons`() = runBlocking<Unit> {
        keepRow()
        val row = kept().read(DAY)!!
        row.map { it.mangaId to it.title } shouldBe (1L..4L).map { it to "Series $it" }
        val like = (row[0].reason as TryNextSeries.Reason.Like).suggestion
        like.entries.map { it.id } shouldBe listOf(1L, 11L)
        like.reasons.map { it.title } shouldBe listOf("Series 91", "Series 92")
        row.drop(2).map { it.reason } shouldBe
            listOf(TryNextSeries.Reason.NotStarted(41), TryNextSeries.Reason.Stopped(7.5))
    }

    @Test
    fun `none on another day, and none before the first`() = runBlocking<Unit> {
        ids() shouldBe null
        keepRow()
        ids(DAY + 1) shouldBe null
        ids(DAY - 1) shouldBe null
    }

    @Test
    fun `none once the library has other series`() = runBlocking<Unit> {
        keepRow()
        manga(50, favorite = true)
        ids() shouldBe null
        val _ = test.exec("DELETE FROM manga WHERE id = 50")
        ids() shouldBe listOf(1L, 2L, 3L, 4L)
        val _ = test.exec("DELETE FROM manga")
        ids() shouldBe null
    }

    @Test
    fun `no locked or hidden series, nor what it leads to`() = runBlocking<Unit> {
        keepRow()
        gates.value = gates(hidden = setOf(2, 3, 11))
        ids() shouldBe listOf(4L)
        // Open for now: the user's own are there, suggestions still would tell
        gates.value = gates(hidden = emptySet(), locked = setOf(3, 91))
        ids() shouldBe listOf(1L, 3L, 4L)
        (kept().read(DAY)!!.first().reason as TryNextSeries.Reason.Like).suggestion.reasons.map { it.id } shouldBe
            listOf(92L)
    }

    @Test
    fun `none for adults when that is off`() = runBlocking<Unit> {
        keepRow()
        gates.value = gates(adult = setOf(3))
        ids() shouldBe listOf(2L, 3L, 4L)
        gates.value = gates(adult = setOf(1))
        ids() shouldBe listOf(1L)
        gates.value = gates(adult = setOf(1, 3), showAdult = true)
        ids() shouldBe listOf(1L, 2L, 3L, 4L)
    }

    @Test
    fun `none turned down or taken off Home`() = runBlocking<Unit> {
        keepRow()
        notInterested.add("Series 2")
        takenOff += 4
        ids() shouldBe listOf(1L, 3L)
        // What led to them all
        takenOff += listOf(91, 92)
        ids() shouldBe listOf(3L)
    }

    @Test
    fun `none of an extension that is gone`() = runBlocking<Unit> {
        keepRow()
        gone += "extension.2"
        // The other source has it still
        ids() shouldBe listOf(11L, 2L, 3L, 4L)
        gone += "extension.3"
        ids() shouldBe listOf(2L, 3L, 4L)
        gone += "extension.9"
        ids() shouldBe listOf(3L, 4L)
    }

    @Test
    fun `none read since`() = runBlocking<Unit> {
        keepRow()
        listOf(1L, 3L).forEach { read(it, at = 2_000) }
        val _ = test.exec("UPDATE history SET read_at = 2000 WHERE manga_id = 4")
        ids() shouldBe listOf(2L)
    }

    @Test
    fun `none whose id is another series' now`() = runBlocking<Unit> {
        keepRow()
        val _ = test.exec("UPDATE manga SET remote_url = '/m/other' || id WHERE id IN (2, 3)")
        ids() shouldBe listOf(1L, 4L)
    }

    @Test
    fun `it stays out of backups`() {
        runBlocking { keepRow() }
        val key = preferences.getAll().keys.single { "try_next" in it }
        Preference.isAppState(key) shouldBe true
    }

    @Test
    fun `the row shows the kept one, then the one worked out, in its order`() = runBlocking<Unit> {
        val own = (1L..4L).map { NotStarted(manga(it, favorite = true), 41) }
        val new = (101L..108L).map { Suggestion(listOf(manga(it)), listOf(manga(it + 800, favorite = true))) }
        val home = MutableStateFlow<HomeContent?>(HomeContent(notStarted = own, complete = true))
        suspend fun TryNext.first() = withTimeout(10.seconds) { row.filterNotNull().first() }.map { it.mangaId }

        val suggestions = MutableStateFlow<List<Suggestion>?>(new)
        val first = TryNext(suggestions, home, preferences, kept()) { DAY }.first()
        withTimeout(10.seconds) { while (ids() == null) kotlinx.coroutines.delay(10) }

        // The next start, ranked otherwise, with nothing worked out yet
        suggestions.value = null
        home.value = null
        val row = TryNext(suggestions, home, preferences, kept()) { DAY }
        row.first() shouldBe first
        suggestions.value = new.reversed()
        home.value = HomeContent(notStarted = own, complete = true)
        row.first() shouldBe first
    }

    private companion object {
        const val DAY = 20L
    }
}
