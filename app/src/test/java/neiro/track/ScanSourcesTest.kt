package neiro.track

import android.content.Context
import eu.kanade.domain.source.interactor.GetIncognitoState
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.domain.track.service.TrackPreferences
import eu.kanade.tachiyomi.data.track.BaseTracker
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.network.HttpException
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.util.system.isOnline
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.runs
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.plus
import kotlinx.coroutines.runBlocking
import mihon.domain.source.interactor.UpdateMangaFromRemote
import mihon.domain.source.models.RemoteMangaUpdate
import neiro.db.TestDatabase
import neiro.library.HiddenSeries
import neiro.network.networkChanges
import neiro.series.FakeSharedPreferences
import neiro.series.SeriesSettings
import neiro.trackers.MihonTracker
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.domain.library.model.LibraryManga
import tachiyomi.domain.manga.interactor.GetLibraryManga
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaTracker
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.domain.track.model.Track
import tachiyomi.domain.track.repository.TrackRepository
import java.io.IOException
import java.util.Collections
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** Whom a scan has asked for ids, and what counts as untracked, over the app's own tables. The sources answer [answers]. */
class ScanSourcesTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val base = TestDatabase(Dispatchers.Unconfined)
    private val preferences = FakeSharedPreferences()
    private val store = AndroidPreferenceStore(preferences)
    private val settings = SeriesSettings(base.db, FakeSharedPreferences(), scope, { false })
    private val aniList = tracker(2)
    private val mal = tracker(1)
    private val kitsu = tracker(3)
    private val loggedIn = MutableStateFlow(listOf(aniList))
    private var incognitoSource = 0L
    private var isOnline = true

    /** What the source says to a series, by its id: ids, an empty map or an error. */
    private val answers = HashMap<Long, suspend () -> Map<MangaTracker, String>>()
    private val asked = Collections.synchronizedList(ArrayList<Long>())

    private val context = mockk<Context>()

    private fun tracker(trackerId: Long): BaseTracker = mockk {
        every { id } returns trackerId
        every { isLoggedIn } answers { loggedIn.value.any { it.id == trackerId } }
        every { isLoggedInFlow } answers { loggedIn.map { isLoggedIn } }
        every { supportsPrivateTracking } returns (trackerId == 2L)
    }

    private val trackerManager = mockk<TrackerManager> {
        every { get(any<Long>()) } answers { loggedIn.value.find { it.id == firstArg<Long>() } }
    }
    private val incognito = mockk<GetIncognitoState> {
        coEvery { await(any()) } answers { firstArg<Long?>() == incognitoSource }
        every { subscribe(any()) } returns flowOf(false)
    }
    private val source = mockk<Source>()
    private val sourceManager = mockk<SourceManager> {
        coEvery { this@mockk.get(any()) } answers { source.takeIf { firstArg<Long>() != GONE } }
        every { sources } returns flowOf(emptyList())
    }
    private val getManga = mockk<GetManga> { coEvery { await(any<Long>()) } coAnswers { manga(firstArg()) } }
    private val tracks = mockk<TrackRepository> {
        coEvery { getTracks() } coAnswers {
            base.rows("SELECT manga_id, tracker_id, private FROM manga_track", 3).map { (id, on, isPrivate) ->
                Track(
                    0, id!!.toLong(), on!!.toLong(), 1, null, "", 0.0, 0.0, 0, 0, 1, 0.0, "", null, null,
                    isPrivate == "1",
                )
            }
        }
        coEvery { getTracksByMangaId(any()) } coAnswers { getTracks().filter { it.mangaId == firstArg<Long>() } }
    }
    private val getLibrary = mockk<GetLibraryManga> {
        coEvery { await() } coAnswers {
            base.rows(
                """
                SELECT id, (SELECT count(*) FROM chapter c WHERE c.manga_id = manga.id AND user_read = 1) FROM manga
                WHERE user_favorite_at IS NOT NULL
                """,
                2,
            ).map { (id, read) ->
                LibraryManga(manga(id!!.toLong())!!, emptyList(), 1, read!!.toLong(), 0, null, null, null)
            }
        }
    }
    private val sourcePreferences = mockk<SourcePreferences> {
        every { incognitoExtensions } returns store.getStringSet("incognito", emptySet())
    }
    private val hidden = HiddenFromSites(incognito, sourcePreferences)
    private val tracking = parts()
    private val sourceAsked = tracking.sourceAsked
    private val updateFromRemote = mockk<UpdateMangaFromRemote> {
        coEvery { this@mockk.invoke(any<Manga>(), any(), any(), any(), any()) } coAnswers {
            val id = firstArg<Manga>().id
            asked += id
            try {
                // As the app stores it, PreviewSourceHooks included
                val ids = answers[id]?.invoke().orEmpty()
                if (ids.isEmpty()) sourceAsked.add(id) else names(id)
                Result.success(RemoteMangaUpdate(manga(id)!!, emptyList()))
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    private val auto = mockk<AutoTracking>(relaxed = true) {
        every { renewed } returns emptyFlow()
        every { allPicks } returns flowOf(emptyMap())
        coEvery { follow(any(), any()) } returns AutoTracking.Followed(emptyMap(), emptyMap())
    }
    private val said = tracking.answers
    private val finder = TrackFinder(
        tracks = tracks,
        trackerManager = trackerManager,
        logins = tracking.logins,
        wishes = tracking.wishes,
        identity = tracking.identity,
        hidden = hidden,
        said = said,
        getLibrary = getLibrary,
    )
    private val untracked = Untracked(
        context = context,
        db = base.db,
        logins = tracking.logins,
        wishes = tracking.wishes,
        sourcePreferences = sourcePreferences,
        incognito = incognito,
        said = said,
        finder = finder,
        preferenceStore = store,
    )
    private var scan = scan()

    private fun parts(): Tracking {
        val trackers = listOf(mal, aniList, kitsu).map { MihonTracker(it, TrackPreferences(store)) }
        return Tracking(
            base.db, base.edits, settings, store, trackers, scope, tracks,
            mockk(
                relaxed = true,
            ),
            hidden::isHidden,
        )
    }

    /** A new one, as after the app was closed. */
    private fun scan(parts: Tracking = parts()) = LibraryScan(
        context = context,
        appScope = scope + Dispatchers.Unconfined,
        getManga = getManga,
        logins = parts.logins,
        said = said,
        wishes = parts.wishes,
        finder = finder,
        sources = ScanSources(base.db, sourceManager, getManga, finder, said, sourceAsked, updateFromRemote),
        identity = parts.identity,
        hidden = hidden,
        auto = auto,
        store = parts.scans,
        choices = parts.choices,
        untracked = untracked,
        within = { setOf(it) },
        preferenceStore = store,
    )

    init {
        HiddenSeries.publish(emptySet(), emptySet())
        mockkObject(ScanWorker.Companion)
        every { ScanWorker.start(any()) } just runs
        every { ScanWorker.goOn(any()) } just runs
        every { ScanWorker.cancel(any()) } just runs
        mockkStatic("eu.kanade.tachiyomi.util.system.NetworkExtensionsKt", "neiro.network.NetworkChangesKt")
        every { context.isOnline() } answers { isOnline }
        every { context.networkChanges() } returns emptyFlow()
        said.setLibrary(listOf(2), true)
    }

    @AfterEach
    fun tearDown() {
        scope.cancel()
        base.close()
        HiddenSeries.reset()
    }

    /** A started series of the library in [source]. */
    private suspend fun has(id: Long, source: Long = 1, isRead: Boolean = true) {
        base.manga(id, source = source, favorite = true)
        base.chapter(id, id)
        val _ = base.exec("UPDATE chapter SET user_read = ? WHERE id = ?", if (isRead) 1 else 0, id)
    }

    /** [source] named an id for a series, here one that isn't in the library. */
    private suspend fun isKnown(source: Long = 1) {
        base.manga(1000 + source, source = source)
        names(1000 + source)
    }

    private suspend fun names(id: Long, ids: String = """{"anilist":"5","myanimelist":"6"}""") {
        val _ = base.exec("UPDATE manga SET remote_trackers = ? WHERE id = ?", ids, id)
    }

    private suspend fun link(id: Long, tracker: Long, isPrivate: Boolean = false) {
        val _ = base.exec(
            """
            INSERT INTO manga_track(manga_id, tracker_id, remote_id, remote_url, title, last_read_chapter,
                total_chapters, last_read_volume, total_volumes, status, score, private)
            VALUES (?, ?, 1, '', '', 0, 0, 0, 0, 0, 0, ?)
            """.trimIndent(),
            id,
            tracker,
            if (isPrivate) 1 else 0,
        )
    }

    private suspend fun manga(id: Long): Manga? = base.rows(
        "SELECT source_id, remote_trackers FROM manga WHERE id = $id",
        2,
    ).singleOrNull()?.let { (source, ids) ->
        Manga.create().copy(
            id = id,
            source = source!!.toLong(),
            url = "/m/$id",
            initialized = true,
            favoriteAt = Instant.fromEpochSeconds(1),
            trackers = if (ids == "{}") emptyMap() else mapOf(MangaTracker.AniList to "5"),
        )
    }

    private fun titles() =
        TitleLookup(context, getManga, finder, tracking.identity, updateFromRemote, sourceAsked, scope)

    /** The user scans the library, for as long as it takes. */
    private suspend fun scanned(longest: Duration = 1.minutes): AutoTracking.Outcome {
        val others = scope.coroutineContext.job.children.toSet()
        scan.start()
        (scope.coroutineContext.job.children.toSet() - others).joinAll()
        return scan.run(longest, pace = Duration.ZERO)
    }

    private suspend fun state() = scan.state.first()

    @Test
    fun `a source is asked for those its ids can lead somewhere, once for each`() = runBlocking<Unit> {
        (1L..9L).forEach { has(it, isRead = it != 2L) }
        has(20, source = GONE)
        has(21, source = 0)
        has(22, source = 5)
        listOf(GONE, 0, 5, 1).forEach { isKnown(it) }
        incognitoSource = 5
        names(3)
        // One he tracks here, one he took off, one in a locked view, and one a library update got
        link(4, 2)
        tracking.wishes.leaveOutEverywhere(manga(5)!!)
        HiddenSeries.publish(emptySet(), locked = setOf(7))
        sourceAsked.add(8)
        answers[9] = { mapOf(MangaTracker.AniList to "5") }
        scanned() shouldBe AutoTracking.Outcome.DONE
        asked shouldContainExactlyInAnyOrder listOf(1L, 6L, 9L)
        coVerify(exactly = 1) { auto.follow(match { it.id == 9L }, any()) }

        // Nor by its page
        titles().askSource(1).await()
        scanned()
        asked.size shouldBe 3
        // Another series can get the id of one that is gone
        base.exec("DELETE FROM manga WHERE id = 1")
        has(1)
        scanned()
        asked.last() shouldBe 1L
    }

    @Test
    fun `only ids that lead to one of his trackers are worth asking for`() = runBlocking<Unit> {
        loggedIn.value = listOf(kitsu, mal)
        isKnown()
        names(1001, """{"kitsu":"7"}""")
        has(1)
        has(2)
        has(3)
        link(2, 3)
        // MangaBaka, which has the other by it, may not be asked
        said.setMangaBaka(false)
        scanned()
        asked shouldContainExactlyInAnyOrder listOf(1L, 3L)

        asked.clear()
        has(4)
        link(4, 3)
        has(5)
        link(5, 1, isPrivate = true)
        said.setMangaBaka(true)
        scanned()
        // Neither has private entries, so the last can go nowhere
        asked shouldContainExactlyInAnyOrder listOf(2L, 4L)
    }

    @Test
    fun `of a source that never named an id one tells for all`() = runBlocking<Unit> {
        (1L..4L).forEach { has(it) }
        link(4, 1)
        loggedIn.value = listOf(aniList, mal)
        scanned() shouldBe AutoTracking.Outcome.DONE
        asked.size shouldBe 1
        state() shouldBe ScanState.Over(0, 0, 0)

        // Its extension was updated
        asked.clear()
        (1L..3L).forEach { answers[it] = { mapOf(MangaTracker.AniList to "$it") } }
        scanned()
        asked shouldContainExactlyInAnyOrder listOf(1L, 2L, 3L)
    }

    @Test
    fun `a source that fails again and again or has too many requests is left alone, the others go on`() =
        runBlocking<Unit> {
            listOf(1L, 2L, 3L).forEach { isKnown(it) }
            (1L..6L).forEach { has(it, source = 1) }
            (11L..14L).forEach { has(it, source = 2) }
            (21L..22L).forEach { has(it, source = 3) }
            (1L..6L).forEach { answers[it] = { throw IOException() } }
            (11L..14L).forEach { answers[it] = { throw HttpException(429) } }
            said.setMangaBaka(false)
            scanned() shouldBe AutoTracking.Outcome.DONE
            asked.groupingBy { it / 10 }.eachCount() shouldBe mapOf(0L to 3, 1L to 1, 2L to 2)
            val reasons = scan.results.first().notTracked.groupBy({ it.reason }, { it.series.id })
            reasons.getValue(NotTracked.SOURCE_UNREACHED) shouldContainExactlyInAnyOrder (1L..6L) + (11L..14L)
            reasons.getValue(NotTracked.NO_LINKS) shouldContainExactlyInAnyOrder listOf(21L, 22L)

            // Those not asked yet come first the next time
            val before = asked.toSet()
            scanned()
            asked.takeLast(4).count { it in before } shouldBe 0
        }

    @Test
    fun `an error of the app's own is one series that failed`() = runBlocking<Unit> {
        isKnown()
        has(1)
        has(2)
        answers[1] = { throw IllegalStateException() }
        scanned() shouldBe AutoTracking.Outcome.DONE
        asked shouldContainExactlyInAnyOrder listOf(1L, 2L)
    }

    @Test
    fun `it goes on with the source where it was, after a lost connection, a time limit and a closed app`() =
        runBlocking<Unit> {
            isKnown()
            (1L..5L).forEach { has(it) }
            val first = CompletableDeferred<Long>()
            (1L..5L).forEach { id ->
                answers[id] = {
                    if (first.complete(id)) {
                        isOnline = false
                        throw IOException()
                    }
                    emptyMap()
                }
            }
            scanned() shouldBe AutoTracking.Outcome.LATER
            state() shouldBe ScanState.Running(0, 5, ScanState.Wait.Connection)
            isOnline = true
            scan = scan()
            verify { ScanWorker.goOn(any()) }
            scan.run(longest = -Duration.INFINITE) shouldBe AutoTracking.Outcome.LATER
            // Meanwhile a library update had one, and he took one off tracking
            val (had, off) = (1L..5L).filter { it != first.await() }
            sourceAsked.add(had)
            tracking.wishes.leaveOutEverywhere(manga(off)!!)
            scan.run(pace = Duration.ZERO) shouldBe AutoTracking.Outcome.DONE
            asked.size shouldBe 4
            asked.count { it == first.await() } shouldBe 2
        }

    @Test
    fun `what may be tracked and is nowhere counts as untracked`() = runBlocking<Unit> {
        (1L..8L).forEach { has(it, isRead = it != 2L) }
        has(21, source = 0)
        has(22, source = 5)
        untracked.count.first() shouldBe 8
        incognitoSource = 5
        untracked.count.first() shouldBe 7
        names(3)
        link(4, 2)
        tracking.wishes.leaveOutEverywhere(manga(5)!!)
        HiddenSeries.publish(emptySet(), locked = setOf(7))
        base.exec("UPDATE manga SET user_favorite_at = NULL WHERE id = 8")
        untracked.count.first() shouldBe 3
        // On a tracker he isn't logged in to it says nothing
        link(6, 1)
        untracked.count.first() shouldBe 3
        loggedIn.value = emptyList()
        untracked.count.first() shouldBe 0
    }

    @Test
    fun `a scan is recommended until he answers once, and only with a tick and a connection`() = runBlocking<Unit> {
        has(1)
        untracked.recommended.first() shouldBe 1
        isOnline = false
        untracked.recommended.first() shouldBe 0
        isOnline = true
        said.setLibrary(listOf(2), false)
        untracked.recommended.first() shouldBe 0
        said.setLibrary(listOf(2), true)
        untracked.answered()
        untracked.recommended.first() shouldBe 0
        asked.shouldBeEmpty()
    }

    @Test
    fun `starting one is an answer too`() = runBlocking<Unit> {
        has(1)
        scanned()
        untracked.recommended.first() shouldBe 0
    }

    @Test
    fun `a page asks a source that never named an id once until the app is closed`() = runBlocking<Unit> {
        (1L..3L).forEach { has(it) }
        has(11, source = 2)
        var titles = titles()
        answers[1] = { throw IOException() }
        listOf(1L, 2L, 1L, 11L, 11L).forEach { titles.askSource(it).await() }
        asked shouldContainExactly listOf(1L, 11L)
        titles = titles()
        titles.askSource(2).await()
        titles.askSource(3).await()
        asked shouldContainExactly listOf(1L, 11L, 2L)
    }

    @Test
    fun `a page asks a source that names ids for each series, until it had none`() = runBlocking<Unit> {
        isKnown()
        (1L..3L).forEach { has(it) }
        answers[1] = { throw IOException() }
        val titles = titles()
        listOf(1L, 1L, 2L, 2L, 3L).forEach { titles.askSource(it).await() }
        asked shouldContainExactly listOf(1L, 1L, 2L, 3L)
    }

    @Test
    fun `a page opened again waits for the same answer of the source`() = runBlocking<Unit> {
        has(1)
        val isAsked = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<Map<MangaTracker, String>>()
        answers[1] = {
            isAsked.complete(Unit)
            answer.await()
        }
        val titles = titles()
        val first = titles.askSource(1)
        isAsked.await()
        val second = titles.askSource(1)
        second.isCompleted shouldBe false
        answer.complete(emptyMap())
        first.await()
        second.await()
        asked shouldContainExactly listOf(1L)
    }

    @Test
    fun `whether to keep a series as asked doesn't take a look at all series`() = runBlocking<Unit> {
        val plan = base.rows("EXPLAIN QUERY PLAN ${SourceAsked.ADD.replace("?", "1")}", 4).map { it[3]!! }
        plan.none { it.startsWith("SCAN") } shouldBe true
        plan.size shouldBe 3
    }

    private companion object {
        /** Its extension isn't here. */
        const val GONE = 99L
    }
}
