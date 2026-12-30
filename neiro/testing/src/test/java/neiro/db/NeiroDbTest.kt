package neiro.db

import app.cash.sqldelight.Query
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import neiro.data.db.NeiroTables
import neiro.db.TestDatabase.Companion.APP_TRIGGERS
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.util.concurrent.atomic.AtomicInteger

class NeiroDbTest {

    private val t = TestDatabase()
    private val db = t.db
    private val table = NeiroTables.SourceMigrator

    @AfterEach
    fun tearDown() = t.close()

    @Test
    fun `binds each kind of argument and reads rows back`() = runTest {
        db.execute("CREATE TEMP TABLE neiro_t_args(a, b, c, d, e, f, g)")
        db.execute(
            "INSERT INTO neiro_t_args VALUES (?, ?, ?, ?, ?, ?, ?)",
            null,
            "text",
            5L,
            7,
            true,
            1.5,
            byteArrayOf(1, 2),
        ) shouldBe 1L
        db.queryOne("SELECT * FROM neiro_t_args") {
            listOf(
                getString(0),
                getString(1),
                getLong(2),
                getLong(3),
                getBoolean(4),
                getDouble(5),
                getBytes(6)?.toList(),
            )
        } shouldBe listOf(null, "text", 5L, 7L, true, 1.5, listOf<Byte>(1, 2))
        db.query("SELECT value FROM json_each(?) ORDER BY value DESC", "[1,3,2]") { getLong(0) } shouldBe
            listOf(3L, 2L, 1L)
        db.queryOne("SELECT 1 WHERE 0") { getLong(0) } shouldBe null
        assertThrows<IllegalArgumentException> { db.execute("SELECT ?", 1.5f) }
    }

    @Test
    fun `a transaction rolls back on a throw`() = runTest {
        t.manga(1)
        runCatching {
            db.transaction {
                db.execute("INSERT INTO neiro_source_migrator VALUES (1, 'e', 1)")
                error("stop")
            }
        }
        db.query("SELECT * FROM neiro_source_migrator") { getLong(0) } shouldBe emptyList()
        db.transaction { db.execute("INSERT INTO neiro_source_migrator VALUES (1, 'e', 1)") }
        db.query("SELECT manga_id FROM neiro_source_migrator") { getLong(0) } shouldBe listOf(1L)
    }

    @Test
    fun `a transaction undone for a failure kept inside it says so`() = runTest {
        assertThrows<IllegalStateException> {
            db.transaction {
                db.execute("INSERT INTO neiro_source_asked VALUES (1)")
                runCatching { t.database.transaction { error("stop") } }
            }
        }
        db.query("SELECT 1 FROM neiro_source_asked") { }.shouldBeEmpty()
    }

    @Test
    fun `changed notifies at once, or once the transaction commits, never after a rollback`() = runTest {
        val notified = AtomicInteger()
        t.driver.addListener(table.name, listener = Query.Listener { notified.incrementAndGet() })
        db.ready()

        db.changed(table)
        notified.get() shouldBe 1

        withContext(Dispatchers.Default) {
            db.transaction {
                db.changed(table)
                notified.get() shouldBe 1
                db.transaction { db.changed(table) }
                notified.get() shouldBe 1
            }
        }
        notified.get() shouldBe 3

        runCatching {
            db.transaction {
                db.changed(table)
                error("stop")
            }
        }
        notified.get() shouldBe 3
    }

    @Test
    fun `changes emits for its tables until cancelled`() = runTest {
        val seen = Channel<Unit>(Channel.UNLIMITED)
        val job = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
            db.changes(table).collect { seen.send(Unit) }
        }
        yield()
        db.changed(table)
        withTimeout(5_000) { seen.receive() }

        db.changed(table, table)
        withTimeout(5_000) { seen.receive() }
        seen.tryReceive().isSuccess shouldBe false

        job.cancel()
        db.changed(table)
        yield()
        seen.tryReceive().isSuccess shouldBe false
    }

    @Test
    fun `a first use inside a transaction refuses the setup instead of waiting for it`() = runTest {
        TestDatabase(hooked = false).use { u ->
            withContext(Dispatchers.Default) {
                u.database.transaction {
                    assertThrows<IllegalStateException> { u.db.ready() }
                }
            }
            u.triggers().shouldBeEmpty()
            u.db.ready()
            u.triggers() shouldBe APP_TRIGGERS
            // Set up, a call inside a transaction goes through
            withContext(Dispatchers.Default) {
                u.db.transaction { u.db.query("SELECT * FROM neiro_source_migrator") { } } shouldBe emptyList()
            }
        }
    }
}
