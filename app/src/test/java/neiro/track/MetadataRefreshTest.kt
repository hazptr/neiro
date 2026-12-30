package neiro.track

import android.content.Context
import eu.kanade.domain.source.interactor.GetIncognitoState
import eu.kanade.domain.source.service.SourcePreferences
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
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import mihon.domain.source.interactor.UpdateMangaFromRemote
import mihon.domain.source.models.RemoteMangaUpdate
import neiro.db.TestDatabase
import neiro.library.HiddenSeries
import neiro.network.networkChanges
import neiro.series.FakeSharedPreferences
import neiro.series.SeriesSettings
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.core.common.preference.Preference
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaTracker
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.domain.track.model.Track
import tachiyomi.domain.track.repository.TrackRepository
import java.io.IOException
import java.util.Collections
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** Refresh metadata over the app's own tables; the sources answer what [answers] has for a series. */
class MetadataRefreshTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val base = TestDatabase()
    private val preferences = FakeSharedPreferences()
    private val store = AndroidPreferenceStore(preferences)
    private val settings = SeriesSettings(base.db, FakeSharedPreferences(), scope, { false })
    private val sourceAsked = SourceAsked(base.db)

    private val aniList = tracker(2)
    private val mal = tracker(1)
    private val loggedIn = MutableStateFlow(listOf(aniList))
    private var incognitoSource = 0L
    private var isOnline = true
    private var isWaiting = false

    @Volatile
    private var isGoingOn = false
    private var cancels = 0

    /** What the source says to a series, by its id: ids, an empty map or an error. */
    private val answers = HashMap<Long, suspend () -> Map<MangaTracker, String>>()
    private val asked = Collections.synchronizedList(ArrayList<Long>())

    private val context = mockk<Context>()

    private fun tracker(trackerId: Long) = mockk<BaseTracker> {
        every { id } returns trackerId
        every { isLoggedIn } returns true
        every { supportsPrivateTracking } returns (trackerId == 2L)
    }

    private val trackerManager = mockk<TrackerManager> {
        every { loggedInTrackers() } answers { loggedIn.value }
        every { loggedInTrackersFlow() } returns loggedIn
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
        coEvery { getTracksByMangaId(any()) } coAnswers {
            val id = firstArg<Long>()
            base.rows("SELECT tracker_id, private FROM manga_track WHERE manga_id = $id", 2).map { (on, isPrivate) ->
                Track(0, id, on!!.toLong(), 1, null, "", 0.0, 0, 1, 0.0, "", null, null, isPrivate == "1")
            }
        }
    }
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

    private val autoTracking = mockk<AutoTracking>(relaxed = true)
    private val said = TrackingAnswers(store, trackerManager)
    private val finder = TrackFinder(tracks, trackerManager, settings, incognito, mockk(), said, mockk(), store)
    private var refresh = refresh()

    /** A new one, as after the app was closed. */
    private fun refresh() = MetadataRefresh(
        context = context,
        appScope = scope,
        db = base.db,
        sourceManager = sourceManager,
        sourcePreferences = mockk<SourcePreferences> {
            every { incognitoExtensions } returns store.getStringSet("incognito", emptySet())
        },
        trackerManager = trackerManager,
        seriesSettings = settings,
        incognito = incognito,
        getManga = getManga,
        said = said,
        finder = finder,
        sourceAsked = sourceAsked,
        updateFromRemote = updateFromRemote,
        autoTracking = autoTracking,
        preferenceStore = store,
    )

    init {
        HiddenSeries.publish(emptySet(), emptySet())
        mockkObject(MetadataRefreshWorker.Companion)
        every { MetadataRefreshWorker.start(any()) } answers { isWaiting = true }
        every { MetadataRefreshWorker.goOn(any()) } answers { isGoingOn = true }
        every { MetadataRefreshWorker.cancel(any()) } answers { cancels++ }
        every { MetadataRefreshWorker.isRunning(any()) } returns flowOf(true)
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
        unmockkObject(MetadataRefreshWorker.Companion)
        unmockkStatic("eu.kanade.tachiyomi.util.system.NetworkExtensionsKt", "neiro.network.NetworkChangesKt")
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
            INSERT INTO manga_track(manga_id, tracker_id, remote_id, remote_url, title, last_chapter_read,
                total_chapters, status, score, private)
            VALUES (?, ?, 1, '', '', 0, 0, 0, 0, ?)
            """.trimIndent(),
            id,
            tracker,
            if (isPrivate) 1 else 0,
        )
    }

    private suspend fun manga(id: Long): Manga? =
        base.rows(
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
        TitleLookup(context, getManga, finder, mockk(), updateFromRemote, sourceAsked, scope, store)

    private suspend fun count() = refresh.count.first()

    /** The user taps Refresh. */
    private suspend fun start() {
        isWaiting = false
        refresh.start()
        refresh.run.first { it != null }
        while (!isWaiting) Thread.sleep(1)
    }

    private suspend fun news() = refresh.news.first()

    @Test
    fun `what Track automatically would follow counts, of sources that named an id before`() = runBlocking<Unit> {
        (1L..9L).forEach { has(it, isRead = it != 2L) }
        has(20, source = GONE)
        has(21, source = 0)
        has(22, source = 5)
        listOf(GONE, 0, 5).forEach { isKnown(it) }
        // Nobody knows yet that its source names any
        count() shouldBe 1
        incognitoSource = 5
        count() shouldBe 0
        isKnown()
        count() shouldBe 8

        names(3)
        link(4, 2)
        finder.leaveOutEverywhere(manga(5)!!)
        finder.leaveOut(manga(6)!!, setOf(2))
        HiddenSeries.publish(emptySet(), locked = setOf(7))
        val _ = base.exec("UPDATE manga SET user_favorite_at = NULL WHERE id = 8")
        count() shouldBe 2

        // One he tracks elsewhere may still be put on this one, and this one on another
        link(9, 1)
        count() shouldBe 2
        loggedIn.value = listOf(aniList, mal)
        said.setLibrary(listOf(1), true)
        count() shouldBe 4

        start()
        refresh.run.first()!!.left.values.flatten() shouldContainExactlyInAnyOrder listOf(1, 4, 6, 9)

        said.setLibrary(listOf(1, 2), false)
        count() shouldBe 0
    }

    @Test
    fun `one counts only where the ids of its source can lead to a tracker`() = runBlocking<Unit> {
        val kitsu = tracker(3)
        loggedIn.value = listOf(kitsu)
        said.setLibrary(listOf(3), true)
        isKnown()
        has(1)
        has(2, source = 2)
        base.manga(1002, source = 2)
        names(1002, """{"kitsu":"7"}""")
        // MangaBaka, which has the one for the other, may not be asked
        said.setMangaBaka(false)
        count() shouldBe 1
        start()
        refresh.run.first()!!.left shouldBe mapOf(2L to listOf(2L))
        refresh.cancel()

        said.setMangaBaka(true)
        count() shouldBe 2
        // It isn't asked by the ids of these
        names(1001, """{"shikimori":"8"}""")
        count() shouldBe 1
    }

    @Test
    fun `one with a private entry counts only for trackers that have those`() = runBlocking<Unit> {
        isKnown()
        loggedIn.value = listOf(aniList, mal)
        said.setLibrary(listOf(1), true)
        has(1)
        link(1, 2, isPrivate = true)
        has(2)
        link(2, 1, isPrivate = true)
        count() shouldBe 1
        start()
        refresh.run.first()!!.left.values.flatten() shouldContainExactly listOf(2L)
    }

    @Test
    fun `one of a source that names no ids yet is asked once it does`() = runBlocking<Unit> {
        (1L..3L).forEach { has(it) }
        sourceAsked.add(1)
        sourceAsked.isAsked(1) shouldBe false
        count() shouldBe 0
        // Its extension was updated
        names(3)
        count() shouldBe 2
        sourceAsked.add(1)
        count() shouldBe 1
    }

    @Test
    fun `one that was asked is never asked again, whoever asked`() = runBlocking<Unit> {
        isKnown()
        (1L..4L).forEach { has(it) }
        // A library update got its details
        sourceAsked.add(1)
        count() shouldBe 3
        answers[2] = { mapOf(MangaTracker.AniList to "5") }
        start()
        refresh.run() shouldBe AutoTracking.Outcome.DONE
        asked shouldContainExactly listOf(2L, 3L, 4L)
        news() shouldBe RefreshRun(total = 3, found = 1)
        count() shouldBe 0

        // Nor by its page
        titles().askSource(3).await()
        asked shouldContainExactly listOf(2L, 3L, 4L)

        refresh.forget()
        news() shouldBe null

        // Another series can get the id of one that is gone
        val _ = base.exec("DELETE FROM manga WHERE id = 4")
        has(4)
        count() shouldBe 1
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
        withTimeoutOrNull(100.milliseconds) { second.join() } shouldBe null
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

    @Test
    fun `one that has its id already is told of, whatever became of it before`() = runBlocking<Unit> {
        isKnown()
        (1L..3L).forEach { has(it) }
        // Its chapters failed after its details came
        answers[1] = {
            names(1)
            throw IOException()
        }
        start()
        // The app was closed after it was fetched
        names(2)
        refresh.run() shouldBe AutoTracking.Outcome.DONE
        asked shouldContainExactly listOf(1L, 3L)
        news() shouldBe RefreshRun(total = 3, found = 2)
        verify(exactly = 1) { autoTracking.onNewId(2) }
    }

    @Test
    fun `new ids are in line before the run is stored without them`() = runBlocking<Unit> {
        isKnown()
        (1L..2L).forEach { has(it) }
        start()
        val stored = ArrayList<List<Long>>()
        coEvery { autoTracking.lineUpNew() } answers {
            val run = preferences.getString(Preference.appStateKey("neiro_metadata_refresh"), "")!!
            stored += Json.decodeFromString<RefreshRun>(run).left.values.flatten()
        }
        refresh.run(savedEvery = Duration.ZERO) shouldBe AutoTracking.Outcome.DONE
        stored.take(2) shouldBe listOf(listOf(1L, 2L), listOf(2L))
    }

    @Test
    fun `one that failed is kept until it is answered, whoever asks`() = runBlocking<Unit> {
        isKnown()
        (1L..2L).forEach { has(it) }
        (1L..2L).forEach { answers[it] = { throw IOException() } }
        start()
        refresh.run() shouldBe AutoTracking.Outcome.DONE
        fun failed() = preferences.getString(Preference.appStateKey("neiro_metadata_refresh_failed"), "")
        failed() shouldBe "[1,2]"
        answers -= 1
        start()
        refresh.run() shouldBe AutoTracking.Outcome.DONE
        failed() shouldBe "[2]"
        // A library update brings it, and the app is opened again
        names(2)
        refresh = refresh()
        val _ = withTimeoutOrNull(5.seconds) { while (failed() != "[]") delay(1) }
        failed() shouldBe "[]"
    }

    @Test
    fun `one that failed stays counted, and nothing is said when no source answered`() = runBlocking<Unit> {
        isKnown()
        has(1)
        has(2)
        answers[1] = { throw IOException() }
        start()
        refresh.run() shouldBe AutoTracking.Outcome.DONE
        // Nothing was found, so there is nothing to say
        news() shouldBe null
        count() shouldBe 1

        answers[1] = { mapOf(MangaTracker.AniList to "5") }
        start()
        refresh.run() shouldBe AutoTracking.Outcome.DONE
        news() shouldBe RefreshRun(total = 1, found = 1)
        coVerify(exactly = 2) { autoTracking.lineUpNew() }
    }

    @Test
    fun `those that failed are asked last the next time, so a source gets done`() = runBlocking<Unit> {
        isKnown()
        (1L..8L).forEach { has(it) }
        (1L..5L).forEach { answers[it] = { throw IOException() } }
        answers[6] = { mapOf(MangaTracker.AniList to "5") }
        start()
        refresh.run() shouldBe AutoTracking.Outcome.DONE
        asked shouldContainExactly listOf(1L, 2L, 3L)

        refresh = refresh()
        start()
        refresh.run() shouldBe AutoTracking.Outcome.DONE
        asked.drop(3) shouldContainExactly listOf(4L, 5L, 6L, 7L, 8L, 1L, 2L, 3L)
        // Of those that were asked
        news() shouldBe RefreshRun(total = 8, found = 1)
        refresh.forget()

        // The one that failed longest ago first
        start()
        refresh.run() shouldBe AutoTracking.Outcome.DONE
        asked.drop(11) shouldContainExactly listOf(4L, 5L, 1L)
    }

    @Test
    fun `one whose work is gone goes on once the app is opened`() = runBlocking<Unit> {
        isKnown()
        has(1)
        start()
        refresh = refresh()
        while (!isGoingOn) Thread.sleep(1)
        refresh.run.first() shouldBe RefreshRun(1, mapOf(1L to listOf(1L)))
    }

    @Test
    fun `an error of the app's own is one series that failed`() = runBlocking<Unit> {
        isKnown()
        has(1)
        has(2)
        coEvery { getManga.await(1L) } throws IllegalStateException()
        start()
        refresh.run() shouldBe AutoTracking.Outcome.DONE
        asked shouldContainExactly listOf(2L)
    }

    @Test
    fun `a source that fails again and again or has too many requests is left alone, the others go on`() =
        runBlocking<Unit> {
            listOf(1L, 2L, 3L).forEach { isKnown(it) }
            (1L..6L).forEach { has(it, source = 1) }
            (11L..14L).forEach { has(it, source = 2) }
            (21L..22L).forEach { has(it, source = 3) }
            listOf(1L, 3L, 4L, 5L).forEach { answers[it] = { throw IOException() } }
            answers[12] = { throw HttpException(429) }
            answers[2] = { mapOf(MangaTracker.AniList to "5") }
            start()
            refresh.run() shouldBe AutoTracking.Outcome.DONE
            // Without those that were left
            news() shouldBe RefreshRun(total = 9, found = 1)
            asked.sorted() shouldContainExactly listOf(1L, 2L, 3L, 4L, 5L, 11L, 12L, 21L, 22L)
            count() shouldBe 8
        }

    @Test
    fun `cancelling stops it, and what isn't fetched stays counted`() = runBlocking<Unit> {
        isKnown()
        (1L..3L).forEach { has(it) }
        val isAsked = CompletableDeferred<Unit>()
        answers[2] = {
            isAsked.complete(Unit)
            awaitCancellation()
        }
        start()
        val work = scope.launch { val _ = refresh.run() }
        isAsked.await()
        refresh.cancel()
        work.cancelAndJoin()
        cancels shouldBe 1
        refresh.run.first() shouldBe null
        news() shouldBe null
        asked shouldContainExactly listOf(1L, 2L)
        count() shouldBe 2
        refresh.run() shouldBe AutoTracking.Outcome.DONE
        asked shouldContainExactly listOf(1L, 2L)
    }

    @Test
    fun `it goes on where it was, after a lost connection, a time limit and a closed app`() = runBlocking<Unit> {
        isKnown()
        (1L..5L).forEach { has(it) }
        answers[1] = { mapOf(MangaTracker.AniList to "5") }
        answers[2] = {
            isOnline = false
            throw IOException()
        }
        start()
        refresh.run() shouldBe AutoTracking.Outcome.LATER
        refresh.run.first() shouldBe RefreshRun(5, mapOf(1L to listOf(2, 3, 4, 5)), found = 1)

        isOnline = true
        answers -= 2
        refresh = refresh()
        refresh.run(longest = Duration.ZERO) shouldBe AutoTracking.Outcome.MORE
        // Meanwhile a library update had one, and he took one off tracking
        sourceAsked.add(3)
        finder.leaveOutEverywhere(manga(4)!!)
        refresh.run(longest = 1.minutes) shouldBe AutoTracking.Outcome.DONE
        asked shouldContainExactly listOf(1L, 2L, 2L, 5L)
        news() shouldBe RefreshRun(total = 5, found = 1)
    }

    @Test
    fun `thousands of series are a few writes`() = runBlocking<Unit> {
        isKnown()
        (1L..300L).forEach { has(it) }
        start()
        val before = preferences.edits
        refresh.run() shouldBe AutoTracking.Outcome.DONE
        asked.size shouldBe 300
        (preferences.edits - before <= 3) shouldBe true
    }

    @Test
    fun `it is recommended until he answers once, and only with a connection`() = runBlocking<Unit> {
        isKnown()
        has(1)
        refresh.recommended.first() shouldBe 1
        isOnline = false
        refresh.recommended.first() shouldBe 0
        isOnline = true
        refresh.notNow()
        refresh.recommended.first() shouldBe 0
        refresh().recommended.first() shouldBe 0
        asked.shouldBeEmpty()
        // The settings still have it
        count() shouldBe 1
    }

    @Test
    fun `starting it is an answer too`() = runBlocking<Unit> {
        isKnown()
        has(1)
        start()
        refresh.run() shouldBe AutoTracking.Outcome.DONE
        has(2)
        refresh.recommended.first() shouldBe 0
        count() shouldBe 1
    }

    private companion object {
        /** Its extension isn't here. */
        const val GONE = 99L
    }
}
