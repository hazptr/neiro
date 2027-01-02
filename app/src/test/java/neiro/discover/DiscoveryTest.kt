package neiro.discover

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import neiro.db.TestDatabase
import neiro.series.FakeSharedPreferences
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaTracker
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

class DiscoveryTest {

    private val test = TestDatabase()
    private val now = 1_000.days.inWholeMilliseconds
    private val related = HashMap<Long, List<Manga>>()
    private val preferences = FakeSharedPreferences()
    private val notInterested = NotInterested(AndroidPreferenceStore(preferences))
    private val gates = MutableStateFlow(DiscoverGates(emptySet(), emptySet(), showAdult = false))
    private val unusable = HashSet<Long>()
    private val hidden = HashSet<Long>()

    private var pause = 50.milliseconds

    private val discovery by lazy {
        Discovery(
            db = test.db,
            database = test.database,
            edits = test.edits,
            related = related::get,
            notInterested = notInterested,
            gates = gates,
            isUsable = { it !in unusable },
            isHidden = { it.id in hidden },
            now = { now },
            pause = pause,
        )
    }

    @AfterEach
    fun close() = test.close()

    /** A series in the database with [read] of 40 chapters read, last [days] ago. */
    private suspend fun series(
        id: Long,
        title: String = "Series $id",
        read: Int = 0,
        days: Int = 1,
        source: Long = 1,
        favorite: Boolean = false,
    ) {
        test.manga(id, source = source, favorite = favorite)
        val _ = test.exec("UPDATE manga SET remote_title = ?, remote_memo = x'7b7d' WHERE id = ?", title, id)
        if (read == 0) return
        val _ = test.exec(
            """
            WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < 40)
            INSERT INTO chapter(id, manga_id, remote_url, remote_name, remote_number, remote_scanlators, remote_order,
                remote_memo, remote_content_access, remote_stats, remote_has_music, user_read, user_bookmark,
                user_last_page_read, state_date_fetch)
            SELECT ? * 100 + i, ?, '/c/' || i, 'Chapter', i, '[]', 0, x'', 0, '{}', 0, i <= ?, 0, 0, 0 FROM n
            """,
            id,
            id,
            read,
        )
        val _ = test.exec(
            "INSERT INTO history(manga_id, chapter_id, read_at, read_duration) VALUES (?, ?, ?, 60000)",
            id,
            id * 100 + 1,
            now - days.days.inWholeMilliseconds,
        )
    }

    private fun title(id: Long, name: String = "New $id", source: Long = 1, genre: List<String>? = null) =
        Manga.create().copy(id = id, source = source, url = "/m/$id", title = name, genre = genre)

    private suspend fun ids() = discovery.read().map { it.best.id }

    @Test
    fun `the one that most read series lead to is first`() = runBlocking<Unit> {
        series(1, read = 5)
        series(2, read = 40)
        series(3, read = 5)
        related[1] = listOf(title(101), title(102))
        related[2] = listOf(title(103))
        related[3] = listOf(title(102))
        val found = discovery.read()
        found.map { it.best.id } shouldBe listOf(102L, 103L, 101L)
        found.first().reasons.map { it.id } shouldBe listOf(1L, 3L)
    }

    @Test
    fun `series with long lists take turns`() = runBlocking<Unit> {
        series(1, read = 5)
        series(2, read = 40)
        related[1] = listOf(title(101), title(102))
        related[2] = listOf(title(201), title(202), title(203))
        ids() shouldBe listOf(201L, 101L, 202L, 102L, 203L)
    }

    @Test
    fun `a series read on two sources has one vote, a title on two sources is one`() = runBlocking<Unit> {
        series(1, "Lantern Road", read = 10)
        series(2, "LANTERN ROAD (Official)", read = 5, source = 2)
        series(3, read = 5)
        related[1] = listOf(title(101, "Rain"))
        related[2] = listOf(title(102, "rain!", source = 2), title(103))
        related[3] = listOf(title(103))
        val found = discovery.read()
        found.map { suggestion -> suggestion.entries.map { it.id } } shouldBe listOf(listOf(103L), listOf(101L, 102L))
        found.last().reasons.map { it.id } shouldBe listOf(1L)
    }

    @Test
    fun `a chapter or two, or long ago, leads to nothing`() = runBlocking<Unit> {
        series(1, read = 2)
        series(2, read = 40, days = 91)
        series(3, read = 3)
        (1L..3L).forEach { related[it] = listOf(title(100 + it)) }
        ids() shouldBe listOf(103L)
    }

    @Test
    fun `nothing the user has, read before or is a spin-off`() = runBlocking<Unit> {
        series(1, "Lantern Road", read = 10)
        series(2, "Owned", favorite = true, source = 2)
        series(3, "Tried", read = 1, days = 500, source = 2)
        related[1] = listOf(title(101, "Owned"), title(102, "TRIED"), title(103, "Lantern Road Zero"), title(104))
        ids() shouldBe listOf(104L)
    }

    @Test
    fun `nothing the user has under another name or by its tracker's id`() = runBlocking<Unit> {
        series(1, read = 10)
        series(2, "Owned", favorite = true, source = 2)
        val _ = test.exec(
            "UPDATE manga SET remote_alt_titles = ?, remote_trackers = ? WHERE id = 2",
            """["Eigen","所有"]""",
            """{"anilist":"12"}""",
        )
        val same = title(103).copy(trackers = mapOf(MangaTracker.AniList to "12"))
        val _ = test.exec(
            """
            INSERT INTO manga_track(manga_id, tracker_id, remote_id, library_id, title, last_read_chapter,
                total_chapters, last_read_volume, total_volumes, status, score, remote_url, start_date, finish_date, private)
            VALUES (2, 1, 34, NULL, '', 0, 0, 0, 0, 0, 0, '', 0, 0, 0)
            """,
        )
        val tracked = title(105).copy(trackers = mapOf(MangaTracker.MyAnimeList to "34"))
        related[1] = listOf(title(101, "EIGEN"), title(102, "所有"), same, tracked, title(104))
        ids() shouldBe listOf(104L)
    }

    @Test
    fun `not interested holds on every source until taken back`() = runBlocking<Unit> {
        series(1, read = 10)
        related[1] = listOf(title(101, "Rain"), title(102))
        notInterested.add("Rain")
        related[1] = listOf(title(109, "RAIN (Color)", source = 2), title(102))
        ids() shouldBe listOf(102L)
        notInterested.remove("Rain")
        ids() shouldBe listOf(109L, 102L)
    }

    @Test
    fun `locked series lead to nothing and never show`() = runBlocking<Unit> {
        series(1, read = 10)
        series(2, read = 10)
        related[1] = listOf(title(101))
        related[2] = listOf(title(102), title(103))
        gates.update { it.copy(locked = setOf(1L, 103L)) }
        ids() shouldBe listOf(102L)
        discovery.reading().map { it.manga.id } shouldBe listOf(2L)
    }

    @Test
    fun `18+ series lead to nothing and never show, unless Home shows them`() = runBlocking<Unit> {
        series(1, read = 10, source = 9)
        series(2, read = 5)
        related[1] = listOf(title(101))
        // One source says so, the other doesn't
        related[2] = listOf(title(102), title(103, "Rain"), title(104, "Rain", genre = listOf("Hentai")))
        gates.update { it.copy(adultSources = setOf(9L)) }
        ids() shouldBe listOf(102L)
        gates.update { it.copy(showAdult = true) }
        ids() shouldBe listOf(101L, 102L, 103L)
    }

    @Test
    fun `sources turned off or read incognito, and series taken off Home, take no part`() = runBlocking<Unit> {
        series(1, read = 10, source = 2)
        series(2, read = 10)
        series(3, read = 10)
        related[1] = listOf(title(101))
        related[2] = listOf(title(102, source = 2), title(103))
        related[3] = listOf(title(104))
        unusable += 2L
        hidden += 3L
        ids() shouldBe listOf(103L)
    }

    @Test
    fun `lists that are the same for every series, or a catalogue, say nothing`() = runBlocking<Unit> {
        (1L..4L).forEach { series(it, read = 10) }
        related[1] = (101L..120L).map(::title)
        related[2] = (101L..120L).map(::title)
        related[3] = (201L..301L).map(::title)
        related[4] = (119L..125L).map(::title)
        ids() shouldBe (119L..125L).toList()
        // Alike by chance
        related.putAll(mapOf(1L to listOf(title(101)), 2L to listOf(title(101))))
        related -= listOf(3L, 4L)
        ids() shouldBe listOf(101L)
    }

    @Test
    fun `without lists there are none`() = runBlocking<Unit> {
        discovery.read().shouldBeEmpty()
        series(1, read = 10)
        discovery.read().shouldBeEmpty()
    }

    @Test
    fun `they follow what the user takes back`() = runBlocking<Unit> {
        series(1, read = 10)
        related[1] = listOf(title(101))
        notInterested.add("New 101")
        withTimeout(10.seconds) {
            discovery.suggestions.first { it != null }!!.shouldBeEmpty()
            while (!preferences.isListenedTo) delay(1)
            notInterested.remove("New 101")
            discovery.suggestions.first { it?.size == 1 }
        }
    }

    @Test
    fun `one added to the library leaves soon, also during a library update`() = runBlocking<Unit> {
        // The change below comes while it lasts
        pause = 500.milliseconds
        series(1, read = 10)
        related[1] = listOf(title(101))
        withTimeout(10.seconds) {
            discovery.suggestions.first { it?.size == 1 }
            test.db.mihonChanged("manga")
            delay(100)
            series(101, title = "New 101", favorite = true)
            test.db.mihonChanged("manga")
            discovery.suggestions.first { it?.isEmpty() == true }
        }
    }

    @Test
    fun `fast with a big library`() = runBlocking<Unit> {
        test.database.transaction {
            (1L..1_500L).forEach {
                series(it, "A Rather Long Series Name $it", read = if (it <= 60) 40 else 0, favorite = true)
            }
        }
        (1L..60L).forEach { related[it] = (0L..29L).map { n -> title(10_000 + (it * 17 + n * 13) % 900) } }
        val _ = discovery.read()
        val times = (1..5).map { measureTime { val _ = discovery.read() } }.sorted()
        println("Discover, 1,500 series and 60 lists: ${times[2]}")
        (times[2] < 1.seconds) shouldBe true
    }
}
