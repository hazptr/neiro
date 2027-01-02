package neiro.track

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import neiro.db.TestDatabase
import neiro.series.FakeSeriesSettings
import neiro.series.FakeSharedPreferences
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaTracker
import tachiyomi.domain.track.repository.TrackRepository
import java.io.IOException
import kotlin.time.Duration

/** What leaves the phone for a series, and what is known of it after. */
class IdentityTest {

    private val base = TestDatabase(Dispatchers.Unconfined)
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private var isHidden = false
    private var isBroken = false

    /** What MangaBaka was asked. */
    private val asked = ArrayList<String>()
    private var entries = emptyList<CatalogEntry>()

    private val catalog = object : Catalog {
        override val restsFor = Duration.ZERO
        override suspend fun called(title: String) = answer(title)
        override suspend fun byId(tracker: MangaTracker, id: String) = answer("$tracker $id").filter {
            it.ids[tracker] ==
                id
        }

        private fun answer(to: String): List<CatalogEntry> {
            asked += to
            if (isBroken) throw IOException()
            return entries
        }
    }
    private val parts = Tracking(
        db = base.db,
        edits = base.edits,
        settings = FakeSeriesSettings(),
        preferences = AndroidPreferenceStore(FakeSharedPreferences()),
        trackers = emptyList(),
        scope = scope,
        tracks = mockk<TrackRepository> { coEvery { getTracksByMangaId(any()) } returns emptyList() },
        catalog = catalog,
        isHidden = { isHidden },
    )
    private val identity = parts.identity
    private val series = Manga.create().copy(
        id = 1,
        source = 7,
        url = "/1",
        title = "Harbour",
        author = "Ito Aki",
        trackers = mapOf(MangaTracker.AniList to "5"),
    )

    init {
        runBlocking { base.manga(1) }
        parts.answers.setMangaBaka(true)
    }

    @AfterEach
    fun tearDown() {
        scope.cancel()
        base.close()
    }

    private fun entry(
        id: Long,
        aniList: Int = 5,
        called: String = "Harbour",
        by: String? = "Aki Ito",
        chapters: Int? = null,
    ) = CatalogEntry(
        id = id,
        type = "manga",
        title = called,
        authors = listOfNotNull(by),
        source = mapOf("anilist" to CatalogEntry.SourceId(JsonPrimitive(aniList))),
        totalChapters = chapters?.let(::JsonPrimitive),
    )

    private suspend fun byIds(of: Manga = series, isHisWord: Boolean = false) =
        identity.ids(of, setOf(MangaTracker.MangaBaka), isHisWord).ids[MangaTracker.MangaBaka]

    /** The entries its name has, by their ids there. */
    private suspend fun byName(of: Manga = series) =
        identity.byName(of)?.map { it.ids.getValue(MangaTracker.MangaBaka) }

    @Test
    fun `nothing of a series that is hidden is asked, or of any without his yes, and that isn't kept as an answer`() =
        runBlocking<Unit> {
            entries = listOf(entry(9))
            suspend fun nothing() {
                byIds() shouldBe null
                byName() shouldBe null
                identity.heard(series, entries)
                identity.knownByName(series) shouldBe null
                identity.reachOf(series, identity.idsOf(series), isHisWord = false).sites.shouldBeEmpty()
                asked.shouldBeEmpty()
            }
            isHidden = true
            withClue("hidden") { nothing() }
            isHidden = false
            parts.answers.setMangaBaka(false)
            withClue("no") { nothing() }
            withClue("his tap doesn't answer that") { byIds(isHisWord = true) shouldBe null }
            parts.answers.setMangaBaka(true)
            byIds() shouldBe "9"
            byName() shouldBe listOf("9")
        }

    @Test
    fun `no answer isn't kept as none, and an answer is asked for once`() = runBlocking<Unit> {
        isBroken = true
        shouldThrow<IOException> { byIds() }
        shouldThrow<IOException> { byName() }
        isBroken = false
        asked.clear()
        // That it knows none is an answer
        repeat(2) {
            byIds() shouldBe null
            byName() shouldBe emptyList()
        }
        asked shouldContainExactly listOf("AniList 5", "Harbour")
        // With another name, or other ids, it is another question
        entries = listOf(entry(9, aniList = 6, called = "Minato"))
        byName(series.copy(title = "Minato", trackers = emptyMap())) shouldBe listOf("9")
        byIds(series.copy(trackers = mapOf(MangaTracker.AniList to "6"))) shouldBe "9"
    }

    @Test
    fun `its other names are asked for only where its title has nothing`() = runBlocking<Unit> {
        entries = listOf(entry(9, called = "Minato"))
        val series = series.copy(altTitles = listOf("Minato", "Pier"))
        byName(series) shouldBe listOf("9")
        asked shouldContainExactly listOf("Harbour", "Minato", "Pier")
        asked.clear()
        byName(series.copy(title = "Minato")) shouldBe listOf("9")
        asked shouldContainExactly listOf("Minato")
    }

    @Test
    fun `an entry he said no to isn't found by the name again, others are`() = runBlocking<Unit> {
        entries = listOf(entry(9), entry(10, by = "Mori Ren"))
        byName() shouldBe listOf("9", "10")
        parts.wishes.itIsNot(series, "9")
        byName() shouldBe listOf("10")
    }

    @Test
    fun `a name is a proof only with its author and as many chapters, and never with other ids`() = runBlocking<Unit> {
        suspend fun proof(vararg found: CatalogEntry, chapter: Int? = 40, of: Manga = series): Proof? {
            base.exec("DELETE FROM neiro_title_match")
            base.exec("DELETE FROM chapter")
            if (chapter != null) {
                base.chapter(1, 1)
                base.exec("UPDATE chapter SET remote_number = ?", "$chapter")
            }
            entries = found.toList()
            return identity.byName(of)!!.first().proof
        }
        proof(entry(9, chapters = 41)) shouldBe Proof.NAME_AND_AUTHOR
        proof(entry(9, chapters = 41), chapter = null) shouldBe Proof.NAME
        proof(entry(9)) shouldBe Proof.NAME
        proof(entry(9, chapters = 200)) shouldBe Proof.NAME
        proof(entry(9, chapters = 41, by = "Mori Ren")) shouldBe Proof.NAME
        proof(entry(9, chapters = 41), of = series.copy(author = null)) shouldBe Proof.NAME
        proof(entry(9, chapters = 41, aniList = 6)) shouldBe Proof.NAME
    }
}
