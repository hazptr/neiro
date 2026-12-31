package neiro.related

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.TimeZoneContext
import mihon.data.database.DatabaseRepositoryImpl
import neiro.data.db.NeiroDb
import neiro.data.db.NeiroSchema
import neiro.db.TestDatabase
import neiro.db.TestDatabase.Companion.APP_TRIGGERS
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tachiyomi.data.Database
import tachiyomi.data.manga.MangaRepositoryImpl
import tachiyomi.domain.manga.model.Manga
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.seconds

/** The store against Mihon's database as the app opens it, Neiro's setup included. */
class RelatedTitlesStoreTest {

    private lateinit var t: TestDatabase
    private lateinit var database: Database
    private lateinit var repository: MangaRepositoryImpl
    private lateinit var store: RelatedTitlesStore
    private lateinit var series: Manga

    private val searches = mutableMapOf<String, () -> List<SManga>>()

    // The stores' change checks
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @TempDir
    lateinit var dir: File

    private val source = object : Source {
        override val id = SOURCE_ID
        override val name = "Source"
        override val supportsLatest = false
        override suspend fun getPopularManga(page: Int) = throw UnsupportedOperationException()
        override suspend fun getLatestUpdates(page: Int) = throw UnsupportedOperationException()
        override suspend fun getSearchManga(page: Int, query: String, filters: FilterList) =
            MangasPage(searches.getValue(query)(), false)
        override suspend fun getMangaUpdate(
            manga: SManga,
            chapters: List<SChapter>,
            fetchDetails: Boolean,
            fetchChapters: Boolean,
        ): SMangaUpdate = throw UnsupportedOperationException()
        override suspend fun getPageList(chapter: SChapter): List<Page> = throw UnsupportedOperationException()
    }

    @BeforeEach
    fun setUp() = runTest {
        t = TestDatabase()
        database = t.database
        repository = MangaRepositoryImpl(database, TimeZoneContext.System, t.edits)
        store = RelatedTitlesStore(t.db, database, repository, t.edits, scope)
        series = local("/series", "Series")
    }

    @AfterEach
    fun tearDown() {
        scope.cancel()
        t.close()
    }

    @Test
    fun `nothing stored before the first fetch`() = runTest {
        store.stored(series.id) shouldBe null
        store.stored(series.id, "series") shouldBe null
    }

    @Test
    fun `stores the source's list in its order, without the series itself or repeats`() = runTest {
        offer("/b", "/series", "/a", "/b", "/c")

        val fetched = store.fetchIfMissing(source, series, null)!!

        fetched.map { it.url } shouldBe listOf("/b", "/a", "/c")
        fetched.all { it.id > 0 } shouldBe true
        store.stored(series.id)!!.map { it.url } shouldBe listOf("/b", "/a", "/c")
        store.stored(series.id)!!.map { it.title } shouldBe listOf("Title /b", "Title /a", "Title /c")
    }

    @Test
    fun `stored titles read as Mihon's own query reads them, in position order`() = runTest {
        offer("/c", "/a", "/b")
        store.fetchIfMissing(source, series, null)
        exec("UPDATE manga SET remote_author = 'Someone', user_notes = 'note', state_initialized = 1")

        val stored = store.stored(series.id)!!

        stored.map { it.url } shouldBe listOf("/c", "/a", "/b")
        stored shouldBe stored.map { repository.getMangaById(it.id) }
    }

    @Test
    fun `a stored section is served without asking the source`() = runTest {
        offer("/a")
        store.fetchIfMissing(source, series, null)
        offer("/b")

        store.fetchIfMissing(source, series, null)!!.map { it.url } shouldBe listOf("/a")
    }

    @Test
    fun `a search is its own section`() = runTest {
        offer("/a")
        store.fetchIfMissing(source, series, null)
        searches["series"] = { titles("/x", "/y") }

        store.refresh(source, series, "series")

        store.stored(series.id)!!.map { it.url } shouldBe listOf("/a")
        store.stored(series.id, "series")!!.map { it.url } shouldBe listOf("/x", "/y")
    }

    @Test
    fun `a refresh replaces the stored section`() = runTest {
        offer("/a", "/b", "/c")
        store.fetchIfMissing(source, series, null)
        offer("/c", "/d")

        store.refresh(source, series, null, afterUpdate = true)

        store.stored(series.id)!!.map { it.url } shouldBe listOf("/c", "/d")
        count("neiro_related_title") shouldBe 2
    }

    @Test
    fun `an explicit refresh asks the source, never the last update's list`() = runTest {
        var asked = 0
        store.offer(series) {
            asked++
            titles("/a")
        }

        // This source gives its list only with updates
        store.refresh(source, series, null) shouldBe null

        asked shouldBe 0
        store.stored(series.id) shouldBe null
    }

    @Test
    fun `an update's list fills once`() = runTest {
        var asked = 0
        store.offer(series) {
            asked++
            titles("/a")
        }
        store.refresh(source, series, null, afterUpdate = true)

        store.refresh(source, series, null, afterUpdate = true) shouldBe null

        asked shouldBe 1
        store.stored(series.id)!!.map { it.url } shouldBe listOf("/a")
    }

    @Test
    fun `an empty answer is stored as empty`() = runTest {
        offer()

        store.fetchIfMissing(source, series, null) shouldBe emptyList()

        store.stored(series.id) shouldBe emptyList()
    }

    @Test
    fun `a failed fetch keeps the stored section`() = runTest {
        offer("/a", "/b")
        store.fetchIfMissing(source, series, null)
        store.offer(series) { throw IOException("HTTP 503") }

        shouldThrow<IOException> { store.refresh(source, series, null, afterUpdate = true) }

        store.stored(series.id)!!.map { it.url } shouldBe listOf("/a", "/b")
    }

    @Test
    fun `a failed write stores neither the links nor new entries`() = runTest {
        store.stored(series.id)
        exec(
            """
            CREATE TRIGGER fail BEFORE INSERT ON neiro_related_title BEGIN SELECT RAISE(ABORT, 'full disk'); END
            """.trimIndent(),
        )
        offer("/a", "/b")

        shouldThrow<Exception> { store.fetchIfMissing(source, series, null) }

        repository.getMangaByUrlAndSourceId("/a", SOURCE_ID) shouldBe null
        count("neiro_related_section") shouldBe 0
    }

    @Test
    fun `existing entries are linked as they are`() = runTest {
        val known = local("/a", "Known title")
        exec(
            """
            UPDATE manga SET remote_cover = 'cover', remote_memo = '{"k":"v"}', state_initialized = 1
            WHERE id = ${known.id}
            """.trimIndent(),
        )
        val before = repository.getMangaById(known.id)
        store.offer(series) {
            titles("/a", "/b").onEach {
                it.thumbnail_url = "other"
                it.initialized = false
            }
        }

        val fetched = store.fetchIfMissing(source, series, null)!!

        fetched.first() shouldBe before
        repository.getMangaById(known.id) shouldBe before
        fetched.last().title shouldBe "Title /b"
    }

    @Test
    fun `a section that lost an entry counts as missing and is fetched again`() = runTest {
        offer("/a", "/b")
        store.fetchIfMissing(source, series, null)
        val a = repository.getMangaByUrlAndSourceId("/a", SOURCE_ID)!!

        exec("DELETE FROM manga WHERE id = ${a.id}")

        store.stored(series.id) shouldBe null
        offer("/a", "/b")
        store.fetchIfMissing(source, series, null)!!.map { it.url } shouldBe listOf("/a", "/b")
        store.stored(series.id)!!.map { it.url } shouldBe listOf("/a", "/b")
    }

    @Test
    fun `a link whose id went to another series counts as gone`() = runTest {
        offer("/a")
        store.fetchIfMissing(source, series, null)
        val a = repository.getMangaByUrlAndSourceId("/a", SOURCE_ID)!!
        exec("DELETE FROM manga WHERE id = ${a.id}")

        local("/new", "New").id shouldBe a.id

        store.stored(series.id) shouldBe null
        RelatedTitlesStore(t.db, database, repository, t.edits, scope).stored(series.id) shouldBe null
        count("neiro_related_title") shouldBe 0
    }

    @Test
    fun `deleting a series takes its sections and links at once, deleting an entry its links`() = runTest {
        val other = local("/other", "Other")
        offer("/a", "/b")
        store.fetchIfMissing(source, series, null)
        store.offer(other) { titles("/a") }
        store.fetchIfMissing(source, other, null)
        searches["word"] = { titles("/x") }
        store.refresh(source, other, "word")
        val b = repository.getMangaByUrlAndSourceId("/b", SOURCE_ID)!!

        exec("DELETE FROM manga WHERE id IN (${other.id}, ${b.id})")

        t.column("SELECT manga_id FROM neiro_related_section") shouldBe listOf("${series.id}")
        t.rows("SELECT manga_id, position FROM neiro_related_title", 2) shouldBe listOf(listOf("${series.id}", "0"))
        store.stored(series.id) shouldBe null
    }

    @Test
    fun `a series that got a deleted one's id shows nothing of its titles`() = runTest {
        val old = local("/old", "Old")
        store.offer(old) { titles("/a", "/b") }
        store.fetchIfMissing(source, old, null)
        searches["word"] = { titles("/x") }
        store.refresh(source, old, "word")
        exec("DELETE FROM manga WHERE id = ${old.id}")

        // As SQLite hands out the highest id again
        t.manga(old.id, "/new", SOURCE_ID)

        store.stored(old.id) shouldBe null
        store.stored(old.id, "word") shouldBe null
        count("neiro_related_section") shouldBe 0
        t.column("SELECT count(*) FROM neiro_related_title WHERE manga_id = ${old.id}") shouldBe listOf("0")
    }

    @Test
    fun `a series deleted between the request and its answer stores nothing`() = runTest {
        // In steps, not a race: the gate holds the answer until the series is gone and its id reused
        val gate = CompletableDeferred<Unit>()
        val old = local("/old", "Old")
        searches["word"] = { titles("/x") }
        val gated = gatedSource(gate) { }

        val fetching = async { store.refresh(gated, old, "word") }
        runCurrent()
        exec("DELETE FROM manga WHERE id = ${old.id}")
        local("/new", "New").id shouldBe old.id
        gate.complete(Unit)

        fetching.await() shouldBe emptyList()
        store.stored(old.id, "word") shouldBe null
        count("neiro_related_section") shouldBe 0
        repository.getMangaByUrlAndSourceId("/x", SOURCE_ID) shouldBe null
    }

    @Test
    fun `a series that got a deleted one's id doesn't wait for the deleted one's fetch`() = runTest {
        val gate = CompletableDeferred<Unit>()
        var asked = 0
        val old = local("/old", "Old")
        searches["word"] = { titles("/x") }
        val gated = gatedSource(gate) { asked++ }

        val oldFetch = async { store.refresh(gated, old, "word") }
        runCurrent()
        exec("DELETE FROM manga WHERE id = ${old.id}")
        val reused = local("/new", "New")
        reused.id shouldBe old.id
        val newFetch = async { store.refresh(gated, reused, "word") }
        runCurrent()
        gate.complete(Unit)

        oldFetch.await() shouldBe emptyList()
        newFetch.await()!!.map { it.url } shouldBe listOf("/x")
        asked shouldBe 2
        store.stored(reused.id, "word")!!.map { it.url } shouldBe listOf("/x")
    }

    @Test
    fun `Clear database while a collector is active makes it read again`() = onThreads {
        val other = local("/other", "Other")
        exec("UPDATE manga SET user_favorite_at = 1 WHERE id = ${series.id}")
        offer("/a", "/b")
        store.fetchIfMissing(source, series, null)
        store.offer(other) { titles("/c") }
        store.fetchIfMissing(source, other, null)
        val reads = Channel<List<String>?>(Channel.UNLIMITED)
        val collecting = launch {
            store.changes(series.id).collect { reads.send(store.stored(series.id)?.map { it.url }) }
        }
        withTimeout(5.seconds) { reads.receive() } shouldBe listOf("/a", "/b")

        // Mihon's own query, as its Clear database screen runs it: the links' entries go, the section stays
        database.mangaQueries.deleteNonLibraryManga(listOf(SOURCE_ID), 0L)

        withTimeout(5.seconds) { reads.receive() } shouldBe null
        collecting.cancel()
    }

    @Test
    fun `dropping keyword sections announces the series`() = runTest {
        searches["old"] = { titles("/x") }
        store.refresh(source, series, "old")
        var changes = 0
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            store.changes(series.id).collect { changes++ }
        }

        store.retainKeywords(series.id, listOf("old"))
        advanceUntilIdle()
        changes shouldBe 1

        store.retainKeywords(series.id, emptyList())
        advanceUntilIdle()
        changes shouldBe 2
    }

    @Test
    fun `Clear database leaves a library series' section missing, so it is fetched again`() = runTest {
        val other = local("/other", "Other")
        exec("UPDATE manga SET user_favorite_at = 1 WHERE id = ${series.id}")
        offer("/a", "/b")
        store.fetchIfMissing(source, series, null)
        store.offer(other) { titles("/c") }
        store.fetchIfMissing(source, other, null)

        // Mihon's own query, as its Clear database screen runs it
        database.mangaQueries.deleteNonLibraryManga(listOf(SOURCE_ID), 0L)

        repository.getMangaById(series.id).url shouldBe "/series"
        count("neiro_related_title") shouldBe 0
        t.column("SELECT manga_id FROM neiro_related_section") shouldBe listOf("${series.id}")
        store.stored(series.id) shouldBe null
        offer("/a", "/b")
        store.fetchIfMissing(source, series, null)!!.map { it.url } shouldBe listOf("/a", "/b")
        store.stored(series.id)!!.map { it.url } shouldBe listOf("/a", "/b")
    }

    @Test
    fun `concurrent refreshes of a section send one request`() = runTest {
        val gate = CompletableDeferred<Unit>()
        var asked = 0
        searches["series"] = { titles("/x") }
        val gated = gatedSource(gate) { asked++ }

        val first = async { store.refresh(gated, series, "series") }
        val second = async { store.refresh(gated, series, "series") }
        val firstLoad = async { store.fetchIfMissing(gated, series, "series") }
        runCurrent()
        gate.complete(Unit)

        listOf(first, second, firstLoad).awaitAll().map { titles -> titles!!.map { it.url } } shouldBe
            List(3) { listOf("/x") }
        asked shouldBe 1
    }

    @Test
    fun `nothing to fetch with leaves the stored section`() = runTest {
        offer("/a")
        store.fetchIfMissing(source, series, null)
        // A new session: no update offered a list, and the source has no other way to give one
        val fresh = RelatedTitlesStore(t.db, database, repository, t.edits, scope)

        fresh.refresh(source, series, null, afterUpdate = true) shouldBe null

        fresh.stored(series.id)!!.map { it.url } shouldBe listOf("/a")
    }

    @Test
    fun `keyword sections the title no longer makes are dropped`() = runTest {
        offer("/a")
        store.fetchIfMissing(source, series, null)
        searches["old"] = { titles("/x") }
        searches["kept"] = { titles("/y") }
        store.refresh(source, series, "old")
        store.refresh(source, series, "kept")

        store.retainKeywords(series.id, listOf("kept", "new"))

        t.column("SELECT keyword FROM neiro_related_section ORDER BY keyword") shouldBe listOf("", "kept")
        t.column("SELECT DISTINCT keyword FROM neiro_related_title ORDER BY keyword") shouldBe listOf("", "kept")
        store.stored(series.id, "old") shouldBe null
        store.stored(series.id, "kept")!!.map { it.url } shouldBe listOf("/y")
    }

    @Test
    fun `announces the series whose titles changed`() = runTest {
        val other = local("/other", "Other")
        var seriesChanges = 0
        var otherChanges = 0
        val collecting = UnconfinedTestDispatcher(testScheduler)
        backgroundScope.launch(collecting) { store.changes(series.id).collect { seriesChanges++ } }
        backgroundScope.launch(collecting) { store.changes(other.id).collect { otherChanges++ } }
        offer("/a")

        store.fetchIfMissing(source, series, null)
        advanceUntilIdle()

        // Once on subscribing, once for the change
        seriesChanges shouldBe 2
        otherChanges shouldBe 1
    }

    @Test
    fun `a slow collector still sees the latest change`() = runTest {
        offer("/a")
        store.fetchIfMissing(source, series, null)
        searches["one"] = { titles("/x") }
        searches["two"] = { titles("/y") }
        var seen = 0
        val reading = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            store.changes(series.id).collect {
                seen++
                if (seen == 1) {
                    reading.complete(Unit)
                    release.await()
                }
            }
        }
        reading.await()

        repeat(40) { store.refresh(source, series, if (it % 2 == 0) "one" else "two") }
        release.complete(Unit)
        advanceUntilIdle()

        // Conflated: the first read, then one for everything that happened while it ran
        seen shouldBe 2
    }

    @Test
    fun `a callback left by a deleted series is not used for the one that got its id`() = runTest {
        val old = local("/old", "Old")
        store.offer(old) { titles("/stale") }
        exec("DELETE FROM manga WHERE id = ${old.id}")
        val reused = local("/new", "New")
        reused.id shouldBe old.id

        store.fetchIfMissing(source, reused, null) shouldBe null

        store.stored(reused.id) shouldBe null
        repository.getMangaByUrlAndSourceId("/stale", SOURCE_ID) shouldBe null
        // Dropped, so it can't be taken later either
        store.refresh(source, reused, null, afterUpdate = true) shouldBe null
    }

    @Test
    fun `a first load and a refresh of the same section send one request`() = runTest {
        val gate = CompletableDeferred<Unit>()
        var asked = 0
        searches["series"] = { titles("/x") }
        val gated = gatedSource(gate) { asked++ }

        val firstLoad = async { store.fetchIfMissing(gated, series, "series") }
        runCurrent()
        val refresh = async { store.refresh(gated, series, "series") }
        runCurrent()
        gate.complete(Unit)

        listOf(firstLoad, refresh).awaitAll().map { titles -> titles!!.map { it.url } } shouldBe
            List(2) { listOf("/x") }
        asked shouldBe 1
    }

    @Test
    fun `a waiter asks again when the fetch it waited for was cancelled`() = runTest {
        val gate = CompletableDeferred<Unit>()
        var asked = 0
        searches["series"] = { titles("/x") }
        val gated = gatedSource(gate) { asked++ }

        val owner = async { store.refresh(gated, series, "series") }
        runCurrent()
        val waiter = async { store.refresh(gated, series, "series") }
        runCurrent()
        owner.cancel()
        runCurrent()
        gate.complete(Unit)

        waiter.await()!!.map { it.url } shouldBe listOf("/x")
        asked shouldBe 2
        store.stored(series.id, "series")!!.map { it.url } shouldBe listOf("/x")
    }

    @Test
    fun `waiters share the failure of the fetch they waited for`() = runTest {
        val gate = CompletableDeferred<Unit>()
        var asked = 0
        searches["series"] = { throw IOException("HTTP 503") }
        val gated = gatedSource(gate) { asked++ }
        // The driver reads on threads of its own: count the reads that came back, so the gate opens only once both
        // waiters are waiting on the owner (a waiter resumes from its read straight into the wait)
        val reads = AtomicInteger()
        val counting = object : SqlDriver by t.driver {
            override fun <R> executeQuery(
                identifier: Int?,
                sql: String,
                mapper: (SqlCursor) -> QueryResult<R>,
                parameters: Int,
                binders: (SqlPreparedStatement.() -> Unit)?,
            ): QueryResult<R> {
                val result = t.driver.executeQuery(identifier, sql, mapper, parameters, binders)
                return QueryResult.AsyncValue { result.await().also { reads.incrementAndGet() } }
            }
        }
        val store = RelatedTitlesStore(NeiroDb(counting, database), database, repository, t.edits, scope)
        store.stored(series.id)
        reads.set(0)

        val owner = async { runCatching { store.refresh(gated, series, "series") } }
        runCurrent()
        val waiters = List(2) { async { runCatching { store.fetchIfMissing(gated, series, "series") } } }
        val deadline = System.nanoTime() + 5.seconds.inWholeNanoseconds
        while (reads.get() < 2) {
            check(System.nanoTime() < deadline) { "waiters never read" }
            runCurrent()
            Thread.sleep(5)
        }
        runCurrent()
        gate.complete(Unit)

        (listOf(owner) + waiters).awaitAll().map { it.exceptionOrNull()?.message } shouldBe List(3) { "HTTP 503" }
        asked shouldBe 1
        // Nothing left in flight: the next ask sends its own request
        searches["series"] = { titles("/y") }
        store.refresh(source, series, "series")!!.map { it.url } shouldBe listOf("/y")
    }

    @Test
    fun `one source fetches one section at a time, other sources run alongside`() = onThreads {
        val other = local("/other", "Other")
        val running = AtomicInteger()
        val most = AtomicInteger()
        val counting = object : Source by source {
            override suspend fun getSearchManga(page: Int, query: String, filters: FilterList): MangasPage {
                most.accumulateAndGet(running.incrementAndGet(), ::maxOf)
                delay(100)
                running.decrementAndGet()
                return MangasPage(titles("/$query"), false)
            }
        }
        listOf(series, other).map { async { store.refresh(counting, it, "word") } }.awaitAll()
        most.get() shouldBe 1

        // Two sources: each request waits until both are sent, which only happens when they run together
        val started = AtomicInteger()
        val both = CompletableDeferred<Unit>()
        val firstDone = CompletableDeferred<Unit>()
        fun barrier(sourceId: Long) = object : Source by source {
            override val id = sourceId
            override suspend fun getSearchManga(page: Int, query: String, filters: FilterList): MangasPage {
                if (started.incrementAndGet() == 2) both.complete(Unit)
                withTimeout(5.seconds) { both.await() }
                // One write at a time: the in-memory test database has a single connection
                if (sourceId != SOURCE_ID) firstDone.await()
                return MangasPage(titles("/$sourceId"), false)
            }
        }
        val first = async {
            store.refresh(barrier(SOURCE_ID), series, "parallel").also { firstDone.complete(Unit) }
        }
        val second = async { store.refresh(barrier(SOURCE_ID + 1), other, "parallel") }
        listOf(first, second).awaitAll().map { titles -> titles!!.map { it.url } } shouldBe
            listOf(listOf("/$SOURCE_ID"), listOf("/${SOURCE_ID + 1}"))
    }

    @Test
    fun `concurrent refreshes from several threads send one request`() = onThreads {
        val gate = CompletableDeferred<Unit>()
        val asked = AtomicInteger()
        val arrived = AtomicInteger()
        searches["series"] = { titles("/x") }
        val gated = gatedSource(gate) { asked.incrementAndGet() }
        val calls = List(8) { i ->
            async {
                arrived.incrementAndGet()
                if (i % 2 == 0) {
                    store.refresh(gated, series, "series")
                } else {
                    store.fetchIfMissing(gated, series, "series")
                }
            }
        }
        withTimeout(5.seconds) { while (arrived.get() < 8 || asked.get() < 1) delay(10) }
        delay(100)
        gate.complete(Unit)

        calls.awaitAll().map { titles -> titles!!.map { it.url } } shouldBe List(8) { listOf("/x") }
        asked.get() shouldBe 1
    }

    @Test
    fun `a shown title opens the entry holding it now`() = runTest {
        offer("/a", "/b")
        val shown = store.fetchIfMissing(source, series, null)!!
        // The highest id, which SQLite hands out again
        val b = shown.last()
        exec("DELETE FROM manga WHERE id = ${b.id}")
        val reused = local("/new", "New")
        reused.id shouldBe b.id

        val entry = store.entry(b)

        entry.id shouldNotBe b.id
        entry.url shouldBe "/b"
        store.entry(shown.first()).id shouldBe shown.first().id
    }

    @Test
    fun `a setup that sweeps keeps the stored sections and drops rows pointing at nothing`() = runTest {
        offer("/a", "/b")
        store.fetchIfMissing(source, series, null)
        // Left by writes without the triggers (a failed setup, an older build)
        exec("INSERT INTO neiro_related_section VALUES (999, '', 0, 1)")
        exec("INSERT INTO neiro_related_title VALUES (999, '', 0, ${series.id}, $SOURCE_ID, '/series')")
        exec("INSERT INTO neiro_related_title VALUES (${series.id}, 'gone', 0, ${series.id}, $SOURCE_ID, '/series')")
        // A setup that sweeps, as after a Mihon migration
        t.uncover()

        NeiroSchema.app.setup(t.driver)

        store.stored(series.id)!!.map { it.url } shouldBe listOf("/a", "/b")
        t.column("SELECT manga_id FROM neiro_related_section") shouldBe listOf("${series.id}")
        count("neiro_related_title") shouldBe 2
        t.triggers() shouldBe APP_TRIGGERS
        exec("DELETE FROM manga WHERE id = ${series.id}")
        count("neiro_related_section") shouldBe 0
        count("neiro_related_title") shouldBe 0
    }

    @Test
    fun `an install with the store's own tables starts the cache again`() = runTest {
        val file = File(dir, "tachiyomi.db")
        TestDatabase(file, hooked = false).use { old ->
            old.manga(1)
            old.manga(2)
            // As the store made them before Neiro's setup knew them, plus the first versions' table
            listOf(
                "CREATE TABLE neiro_related_titles(manga_id INTEGER NOT NULL, query TEXT, titles TEXT)",
                "INSERT INTO neiro_related_titles VALUES (1, NULL, '[]')",
                """
                CREATE TABLE IF NOT EXISTS neiro_related_section(
                    manga_id INTEGER NOT NULL,
                    keyword TEXT NOT NULL,
                    fetched_at INTEGER NOT NULL,
                    title_count INTEGER NOT NULL,
                    PRIMARY KEY(manga_id, keyword)
                ) WITHOUT ROWID
                """.trimIndent(),
                """
                CREATE TABLE IF NOT EXISTS neiro_related_title(
                    manga_id INTEGER NOT NULL,
                    keyword TEXT NOT NULL,
                    position INTEGER NOT NULL,
                    related_id INTEGER NOT NULL,
                    related_source INTEGER NOT NULL,
                    related_url TEXT NOT NULL,
                    PRIMARY KEY(manga_id, keyword, position)
                ) WITHOUT ROWID
                """.trimIndent(),
                "CREATE INDEX IF NOT EXISTS neiro_related_title_related ON neiro_related_title(related_id)",
                "INSERT INTO neiro_related_section VALUES (1, '', 0, 1), (9, '', 0, 1)",
                "INSERT INTO neiro_related_title VALUES (1, '', 0, 2, 1, '/m/2'), (9, '', 0, 2, 1, '/m/2')",
            ).forEach { old.exec(it) }
        }

        TestDatabase.app(file, DatabaseRepositoryImpl(lazy { error("Not used") })).use { opened ->
            tables(opened) shouldBe listOf("neiro_related_section", "neiro_related_title")
            opened.rows(
                "SELECT name, version FROM neiro_schema WHERE name LIKE 'neiro_related%' ORDER BY name",
                2,
            ) shouldBe listOf(listOf("neiro_related_section", "2"), listOf("neiro_related_title", "2"))
            opened.column("SELECT count(*) FROM neiro_related_section") shouldBe listOf("0")
            opened.column("SELECT count(*) FROM neiro_related_title") shouldBe listOf("0")
            opened.triggers() shouldBe APP_TRIGGERS
            opened.column("PRAGMA foreign_key_check").shouldBeEmpty()

            val repository = MangaRepositoryImpl(opened.database, TimeZoneContext.System, opened.edits)
            val store = RelatedTitlesStore(opened.db, opened.database, repository, opened.edits, scope)
            val first = repository.insertNetworkManga(
                listOf(Manga.create().copy(source = SOURCE_ID, url = "/first", title = "First")),
            ).single()
            store.stored(first.id) shouldBe null
            store.offer(first) { titles("/x") }
            store.fetchIfMissing(source, first, null)!!.map { it.url } shouldBe listOf("/x")
            opened.exec("DELETE FROM manga WHERE id = ${first.id}")
            opened.column("SELECT count(*) FROM neiro_related_title") shouldBe listOf("0")
        }
    }

    @Test
    fun `an install with the first build's foreign key tables is rebuilt without them`() = runTest {
        val file = File(dir, "tachiyomi.db")
        TestDatabase(file, hooked = false).use { old ->
            old.manga(1)
            old.manga(2)
            listOf(
                """
                CREATE TABLE neiro_related_section(
                    manga_id INTEGER NOT NULL REFERENCES manga(id) ON DELETE CASCADE, keyword TEXT NOT NULL,
                    fetched_at INTEGER NOT NULL, PRIMARY KEY(manga_id, keyword)) WITHOUT ROWID
                """.trimIndent(),
                """
                CREATE TABLE neiro_related_title(
                    manga_id INTEGER NOT NULL, keyword TEXT NOT NULL, position INTEGER NOT NULL,
                    related_id INTEGER NOT NULL REFERENCES manga(id) ON DELETE CASCADE,
                    PRIMARY KEY(manga_id, keyword, position),
                    FOREIGN KEY(manga_id, keyword) REFERENCES neiro_related_section(manga_id, keyword) ON DELETE CASCADE
                ) WITHOUT ROWID
                """.trimIndent(),
                "INSERT INTO neiro_related_section VALUES (1, '', 0)",
                "INSERT INTO neiro_related_title VALUES (1, '', 0, 2)",
            ).forEach { old.exec(it) }
        }

        TestDatabase.app(file, DatabaseRepositoryImpl(lazy { error("Not used") })).use { opened ->
            tables(opened) shouldBe listOf("neiro_related_section", "neiro_related_title")
            listOf("neiro_related_section", "neiro_related_title").forEach { table ->
                opened.column("SELECT count(*) FROM pragma_foreign_key_list('$table')") shouldBe listOf("0")
                opened.column("SELECT count(*) FROM $table") shouldBe listOf("0")
            }
            opened.column("SELECT name FROM pragma_table_info('neiro_related_section')") shouldContain "title_count"
            opened.triggers() shouldBe APP_TRIGGERS
        }
    }

    /** The test source, counting each search in [onAsk] and answering once [gate] opens. */
    private fun gatedSource(gate: CompletableDeferred<Unit>, onAsk: () -> Unit) = object : Source by source {
        override suspend fun getSearchManga(page: Int, query: String, filters: FilterList): MangasPage {
            onAsk()
            gate.await()
            return source.getSearchManga(page, query, filters)
        }
    }

    /** [block] on a pool of real threads, not runTest's single one. */
    private fun onThreads(block: suspend CoroutineScope.() -> Unit) = runBlocking {
        Executors.newFixedThreadPool(4).asCoroutineDispatcher().use { pool -> withContext(pool, block) }
    }

    private suspend fun local(url: String, title: String): Manga = repository.insertNetworkManga(
        listOf(Manga.create().copy(source = SOURCE_ID, url = url, title = title)),
    ).single()

    private fun offer(vararg urls: String) {
        store.offer(series) { titles(*urls) }
    }

    private fun titles(vararg urls: String) = urls.map { url ->
        SManga.create().apply {
            this.url = url
            title = "Title $url"
        }
    }

    private suspend fun exec(sql: String) {
        t.exec(sql)
    }

    private suspend fun count(table: String): Long = t.column("SELECT count(*) FROM $table").single()!!.toLong()

    private suspend fun tables(on: TestDatabase): List<String?> =
        on.column("SELECT name FROM sqlite_master WHERE type = 'table' AND name LIKE 'neiro_related%' ORDER BY name")

    private companion object {
        const val SOURCE_ID = 1L
    }
}
