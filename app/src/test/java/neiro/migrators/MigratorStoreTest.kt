package neiro.migrators

import android.database.SQLException
import app.cash.sqldelight.Query
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import mihon.data.database.DatabaseRepositoryImpl
import neiro.db.TestDatabase
import neiro.db.TestDatabase.Companion.APP_TRIGGERS
import neiro.db.TestDatabase.Companion.APP_VERSIONS
import neiro.downloads.DownloadIndex
import neiro.readinglog.ReadingLog
import neiro.track.Tracking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

class MigratorStoreTest {

    @TempDir
    lateinit var dir: File

    private val opened = mutableListOf<TestDatabase>()

    private fun open(t: TestDatabase = TestDatabase()) = t.also { opened += it }

    private fun TestDatabase.store() = MigratorStore(db, ReadingLog(db), DownloadIndex(db))

    @AfterEach
    fun tearDown() = opened.forEach { it.close() }

    @Test
    fun `entries are those in the library`() = runTest {
        val t = open()
        t.manga(3, source = 7, favorite = true)
        t.manga(1, source = 9, favorite = true)
        t.manga(2)
        t.store().entries() shouldBe listOf(OfferCandidate(1, 9), OfferCandidate(3, 7))
    }

    @Test
    fun `versions are kept per entry and extension and only go up`() = runTest {
        val t = open()
        (1L..3L).forEach { t.manga(it) }
        val store = t.store()
        store.versions("a").shouldBeEmpty()

        store.advance("a", listOf(1, 2), 2)
        store.advance("b", listOf(1), 5)
        store.advance("a", listOf(2, 3), 1)
        store.advance("a", emptyList(), 9)

        store.versions("a") shouldBe mapOf(1L to 2, 2L to 2, 3L to 1)
        store.versions("b") shouldBe mapOf(1L to 5)
        store.advance("a", listOf(3), 4)
        store.versions("a") shouldBe mapOf(1L to 2, 2L to 2, 3L to 4)
        store.versions("c").shouldBeEmpty()
    }

    @Test
    fun `advance skips entries already deleted`() = runTest {
        val t = open()
        t.manga(1)
        t.manga(2)
        val store = t.store()
        t.exec("DELETE FROM manga WHERE id = 2")

        store.advance("a", listOf(1, 2, 9), 1)

        store.versions("a") shouldBe mapOf(1L to 1)
        t.manga(null, url = "/m/new")
        t.column("SELECT id FROM manga WHERE remote_url = '/m/new'") shouldBe listOf("2")
        store.versions("a") shouldBe mapOf(1L to 1)
    }

    @Test
    fun `an entry's versions go when it is deleted and a reused id starts without any`() = runTest {
        val t = open()
        t.manga(1)
        t.manga(2)
        val store = t.store()
        store.advance("a", listOf(1, 2), 3)

        t.exec("DELETE FROM manga WHERE id = 2")
        store.versions("a") shouldBe mapOf(1L to 3)

        // Mihon's ids aren't AUTOINCREMENT: the next series gets the deleted highest id
        t.manga(null, url = "/m/new")
        t.column("SELECT id FROM manga WHERE remote_url = '/m/new'") shouldBe listOf("2")
        store.versions("a") shouldBe mapOf(1L to 3)
    }

    @Test
    fun `move re-keys entries swapping urls, keeps their versions and tells manga listeners`() = runTest {
        val t = open()
        t.manga(1, url = "/a")
        t.manga(2, url = "/b")
        t.manga(3, url = "/b", source = 2)
        val store = t.store()
        store.advance("e", listOf(1, 2), 1)
        val notified = AtomicInteger()
        t.driver.addListener("manga", listener = Query.Listener { notified.incrementAndGet() })

        store.move(2, emptyMap())
        notified.get() shouldBe 0

        store.move(2, mapOf(1L to "/b", 2L to "/a", 3L to "/c"))
        t.rows("SELECT id, source_id, remote_url FROM manga ORDER BY id", 3) shouldBe listOf(
            listOf("1", "2", "/b"),
            listOf("2", "2", "/a"),
            listOf("3", "2", "/c"),
        )
        notified.get() shouldBe 1
        store.versions("e") shouldBe mapOf(1L to 1, 2L to 1)
    }

    @Test
    fun `a series that gets another source is asked for tracker ids again, one that stays isn't`() = runTest {
        val t = open()
        listOf(1L, 2L, 3L).forEach { t.manga(it, source = if (it == 1L) 1 else 2) }
        t.exec("UPDATE manga SET remote_trackers = '{\"al\":\"5\"}' WHERE id = 3")
        t.exec("INSERT INTO neiro_source_asked VALUES (1), (2)")
        t.store().move(2, mapOf(1L to "/a", 2L to "/b"))
        val asked = Tracking(
            t.db,
            t.edits,
            mockk(relaxed = true),
            InMemoryPreferenceStore(),
            emptyList(),
            backgroundScope,
            mockk(),
            mockk(),
            { false },
        ).sourceAsked
        asked.isAsked(1) shouldBe false
        asked.isAsked(2) shouldBe true
    }

    @Test
    fun `move inside a caller's transaction tells manga listeners once it commits, never on a rollback`() = runTest {
        val t = open()
        t.manga(1, url = "/a")
        val store = t.store()
        val notified = AtomicInteger()
        t.driver.addListener("manga", listener = Query.Listener { notified.incrementAndGet() })

        withContext(Dispatchers.Default) {
            runCatching {
                t.db.transaction {
                    store.move(2, mapOf(1L to "/b"))
                    error("stop")
                }
            }
        }
        notified.get() shouldBe 0
        t.column("SELECT remote_url FROM manga") shouldBe listOf("/a")

        withContext(Dispatchers.Default) {
            t.db.transaction {
                store.move(2, mapOf(1L to "/b"))
                notified.get() shouldBe 0
            }
        }
        notified.get() shouldBe 1
        t.column("SELECT remote_url FROM manga") shouldBe listOf("/b")
    }

    @Test
    fun `a failed move leaves every entry where it was`() = runTest {
        val t = open()
        t.manga(1, url = "/a")
        t.manga(2, url = "/b")
        t.manga(3, url = "/taken", source = 2)
        val store = t.store()

        // Mihon's unique (source, url) key; SQL errors carry no message here
        assertThrows<SQLException> { store.move(2, mapOf(1L to "/x", 2L to "/taken")) }
        t.rows("SELECT id, source_id, remote_url FROM manga ORDER BY id", 3) shouldBe listOf(
            listOf("1", "1", "/a"),
            listOf("2", "1", "/b"),
            listOf("3", "2", "/taken"),
        )
        store.move(2, mapOf(1L to "/x", 2L to "/y"))
        t.rows("SELECT id, source_id, remote_url FROM manga ORDER BY id", 3) shouldBe listOf(
            listOf("1", "2", "/x"),
            listOf("2", "2", "/y"),
            listOf("3", "2", "/taken"),
        )
    }

    @Test
    fun `an install's table from before the helper is adopted with its rows`() = runTest {
        val file = File(dir, "tachiyomi.db")
        TestDatabase(file, hooked = false).use {
            (1L..3L).forEach { id -> it.manga(id) }
            // As the store created it before Neiro's setup existed
            it.exec(
                """
                CREATE TABLE IF NOT EXISTS neiro_source_migrator(
                    manga_id INTEGER NOT NULL,
                    extension TEXT NOT NULL,
                    version INTEGER NOT NULL,
                    PRIMARY KEY(manga_id, extension)
                )
                """.trimIndent(),
            )
            it.exec("INSERT INTO neiro_source_migrator VALUES (1, 'a', 2), (2, 'a', 7), (2, 'b', 1), (3, 'a', 1)")
            // Left by a series deleted while the store had not opened yet
            it.exec("INSERT INTO neiro_source_migrator VALUES (9, 'a', 4)")
            it.triggers().shouldBeEmpty()
        }

        val t = open(TestDatabase.app(file, DatabaseRepositoryImpl(lazy { error("Not used") })))
        val store = t.store()
        store.versions("a") shouldBe mapOf(1L to 2, 2L to 7, 3L to 1)
        store.versions("b") shouldBe mapOf(2L to 1)
        t.rows("SELECT name, version FROM neiro_schema WHERE name != 'neiro_schema' ORDER BY name", 2) shouldBe
            APP_VERSIONS
        t.triggers() shouldBe APP_TRIGGERS

        store.advance("a", listOf(1, 2), 3)
        store.versions("a") shouldBe mapOf(1L to 3, 2L to 7, 3L to 1)
        t.exec("DELETE FROM manga WHERE id = 3")
        store.versions("a") shouldBe mapOf(1L to 3, 2L to 7)
    }
}
