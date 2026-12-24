package neiro.home

import eu.kanade.tachiyomi.core.security.SecurityPreferences.SecureScreenMode
import io.kotest.assertions.nondeterministic.eventually
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import neiro.db.TestDatabase
import neiro.library.HiddenSeries
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException
import kotlin.time.Duration.Companion.seconds

class SavedPagesTest {

    @TempDir
    lateinit var dir: File

    private val test = TestDatabase()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var time = 1_000_000L

    private fun pages(maxPages: Int = 12, maxBytes: Long = 1_000, largePages: Int = 12) = SavedPages(
        test.db,
        dir,
        maxPages,
        maxBytes,
        largePages,
        shrink = { from, to -> to.writeBytes(from.readBytes().take(3).toByteArray().also { check(it.size == 3) }) },
    ) { time }

    @AfterEach
    fun close() {
        scope.cancel()
        HiddenSeries.reset()
        test.close()
    }

    private suspend fun series(vararg ids: Long) = ids.forEach { id ->
        test.manga(id)
        test.chapter(id, id)
        test.exec("INSERT INTO history(manga_id, chapter_id, read_at, read_duration) VALUES (?, ?, 5, 5)", id, id)
    }

    private suspend fun SavedPages.keep(id: Long, bytes: Int = 10): File {
        time++
        val file = newFile(id)
        save(SavedPage(id, id, 0.5, 3, null, PageCrop.FULL, file, time)) {
            it.write(ByteArray(bytes))
        }
        return file
    }

    private fun files() = dir.list().orEmpty().toList()

    @Test
    fun `a page comes back as it was kept`() = runBlocking<Unit> {
        series(1)
        val file = pages().keep(1)
        val page = pages().of(listOf(1, 2)).values.single()
        page shouldBe SavedPage(1, 1, 0.5, 3, null, PageCrop.FULL, file, time)
        file.length() shouldBe 10
    }

    @Test
    fun `a series has one picture, the last`() = runBlocking<Unit> {
        series(1)
        val pages = pages()
        pages.keep(1)
        val last = pages.keep(1)
        files() shouldBe listOf(last.name)
        pages.of(listOf(1)).getValue(1).file shouldBe last
    }

    @Test
    fun `the oldest go over the limits, the newest stays whatever its size`() = runBlocking<Unit> {
        series(1, 2, 3, 4)
        val few = pages(maxPages = 2)
        (1L..3L).forEach { few.keep(it) }
        few.of(listOf(1, 2, 3)).keys shouldBe setOf(2L, 3L)
        val small = pages(maxBytes = 100)
        small.keep(4, bytes = 500)
        small.of(listOf(1, 2, 3, 4)).keys shouldBe setOf(4L)
        files().size shouldBe 1
    }

    @Test
    fun `older pictures are made smaller once, and stay with their series`() = runBlocking<Unit> {
        series(1, 2, 3)
        val pages = pages(largePages = 1)
        (1L..3L).forEach { pages.keep(it) }
        val kept = pages.of(listOf(1, 2, 3))
        kept.mapValues { it.value.file!!.length() } shouldBe mapOf(1L to 3L, 2L to 3L, 3L to 10L)
        files() shouldContainExactlyInAnyOrder kept.values.map { it.file!!.name }
        pages.sweep()
        pages.of(listOf(1, 2, 3)) shouldBe kept
    }

    @Test
    fun `a picture that can't be written leaves nothing`() = runBlocking<Unit> {
        series(1)
        val pages = pages()
        pages.save(SavedPage(1, 1, 0.5, 3, null, PageCrop.FULL, pages.newFile(1), time)) { throw IOException() }
        pages.of(listOf(1)) shouldBe emptyMap()
        files() shouldBe emptyList()
    }

    @Test
    fun `a strip has its place and no picture`() = runBlocking<Unit> {
        series(1, 2)
        val pages = pages(maxPages = 1)
        pages.keep(1)
        val place = SavedPage(1, 1, 0.5, 3, SavedPage.StripTop(2, 0.25), PageCrop.FULL, file = null, time)
        pages.save(place) { error("Nothing to write") }
        pages.of(listOf(1)).values.single() shouldBe place
        pages.strips shouldBe setOf(1L)
        files() shouldBe emptyList()
        // It takes no other's room
        pages.keep(2)
        pages.of(listOf(1, 2)).keys shouldBe setOf(1L, 2L)
        // Read page by page again
        pages.keep(1)
        pages.strips shouldBe emptySet()
    }

    @Test
    fun `a picture kept of a strip before goes, its place stays`() = runBlocking<Unit> {
        series(1)
        val pages = pages()
        val top = SavedPage.StripTop(2, 0.25)
        pages.save(SavedPage(1, 1, 0.5, 3, top, PageCrop.FULL, pages.newFile(1), time)) { it.write(1) }
        pages.sweep()
        files() shouldBe emptyList()
        val place = pages.of(listOf(1)).values.single()
        place.top shouldBe top
        place.file shouldBe null
        pages.strips shouldBe setOf(1L)
    }

    @Test
    fun `nothing is kept of a series that isn't there`() = runBlocking<Unit> {
        pages().keep(9)
        files() shouldBe emptyList()
    }

    @Test
    fun `a picture goes with its series and with its history`() = runBlocking<Unit> {
        series(1, 2, 3)
        val pages = pages()
        val files = (1L..3L).associateWith { pages.keep(it) }
        test.exec("DELETE FROM manga WHERE id = 1")
        test.exec("DELETE FROM history WHERE manga_id = 2")
        // The history of a series just read may come after its picture
        pages.sweep()
        pages.of(listOf(1, 2, 3)).keys shouldBe setOf(2L, 3L)
        time += 120_000
        pages.sweep()
        pages.of(listOf(1, 2, 3)).keys shouldBe setOf(3L)
        files() shouldBe listOf(files.getValue(3).name)
    }

    @Test
    fun `locking a series drops its picture, a secure screen drops them all`() = runBlocking<Unit> {
        series(1, 2, 3)
        val pages = pages()
        (1L..3L).forEach { pages.keep(it) }
        val locked = MutableStateFlow(emptySet<Long>())
        val secure = MutableStateFlow(false)
        pages.watch(scope, locked, secure)
        locked.value = setOf(2)
        eventually(5.seconds) {
            files().map { it.substringBefore('-') } shouldContainExactlyInAnyOrder listOf("1", "3")
        }
        secure.value = true
        eventually(5.seconds) { files() shouldBe emptyList() }
        pages.of(listOf(1, 2, 3)) shouldBe emptyMap()
    }

    @Test
    fun `nothing is kept in incognito, on a secure screen, of a locked series, or before that is known`() {
        fun mayKeep(id: Long = 1, incognito: Boolean? = false, secure: SecureScreenMode = SecureScreenMode.INCOGNITO) =
            SavedPages.mayKeep(id, incognito, secure)
        mayKeep() shouldBe false
        // Series 2 is in a view with a lock that is open for now
        HiddenSeries.publish(hidden = emptySet(), locked = setOf(2))
        mayKeep() shouldBe true
        mayKeep(id = 2) shouldBe false
        mayKeep(incognito = true) shouldBe false
        mayKeep(incognito = null) shouldBe false
        mayKeep(secure = SecureScreenMode.ALWAYS) shouldBe false
        mayKeep(secure = SecureScreenMode.NEVER) shouldBe true
    }
}
