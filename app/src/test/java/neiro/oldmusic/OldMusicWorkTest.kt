package neiro.oldmusic

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import neiro.downloads.Crash
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException

class OldMusicWorkTest {

    @TempDir
    lateinit var dir: File

    private val fixture = OldMusicFixture()
    private val storage = fixture.storage
    private var place: Storage? = Storage("", "/.local")
    private lateinit var work: OldMusicWork

    /** The app started again. */
    private fun restart() {
        work = OldMusicWork(File(dir, "state.json"), fixture.fs, fixture.converter) { place }
    }

    @BeforeEach
    fun setUp() {
        restart()
        OldMusicFixture.mockAndroid()
    }

    @AfterEach
    fun tearDown() = OldMusicFixture.unmockAndroid()

    private val state get() = work.state.value

    private fun line(hidden: Set<Long> = emptySet()) = state.line(0f, hidden, isOn = true)

    private fun check() = runBlocking { work.check() }

    private fun run() = runBlocking {
        work.change { it.copy(phase = Phase.RUNNING) }
        work.run()
    }

    @Test
    fun `asks once everything was looked through, folders and small CBZs first`() {
        fixture.putCbz("Big.cbz", oldChapter + ("006.jpg" to ByteArray(9000)))
        fixture.putCbz("Small.cbz")
        fixture.putFolder("Folder")
        storage.putFolder("/.local/Mine", "Ch 1", oldChapter)
        storage.putFolder("/Src/Other", "Ch 1", oldChapter - "bgm.json")
        line() shouldBe null

        check() shouldBe false

        line() shouldBe OldMusicLine.Ask(4, later = false)
        state.left.map { it.name } shouldBe listOf("Ch 1", "Folder", "Small.cbz", "Big.cbz")
        state.line(0f, emptySet(), isOn = false) shouldBe null
        work.change { it.copy(phase = Phase.LATER) }
        restart()
        line() shouldBe OldMusicLine.Ask(4, later = true)

        run() shouldBe End.DONE
        state.done shouldBe 4
        state.left shouldBe emptyList()
    }

    @Test
    fun `without storage it isn't looked through, and another storage is`() {
        fixture.putFolder("Ch 1")
        place = null
        check() shouldBe false
        state.scanned shouldBe false

        place = Storage("/Elsewhere", null)
        val _ = storage.mkdirs("/Elsewhere")
        val _ = check()
        state.scanned shouldBe true
        line() shouldBe null

        place = Storage("", null)
        val _ = check()
        line() shouldBe OldMusicLine.Ask(1, later = false)
    }

    @Test
    fun `a killed run goes on counting where it was`() {
        repeat(3) { fixture.putFolder("Ch $it") }
        val _ = check()
        storage.crashAt = storage.ops + 8
        try {
            val _ = run()
        } catch (_: Crash) {
        }
        storage.crashAt = Int.MAX_VALUE
        restart()
        state.phase shouldBe Phase.RUNNING
        val at = state.at
        state.total shouldBe 3

        check() shouldBe true
        runBlocking { work.run() } shouldBe End.DONE
        state.done shouldBe 3
        (at < 3) shouldBe true
    }

    @Test
    fun `the storage going away stops it, and no chapter failed`() {
        fixture.putFolder("Ch 1")
        fixture.putCbz("Ch 2.cbz")
        val _ = check()
        fixture.files.onWrite = {
            if (state.done == 1) {
                place = null
                throw IOException("EIO")
            }
        }

        run() shouldBe End.LOST
        state.done shouldBe 1
        state.failed shouldBe emptyList()
        state.left.map { it.name } shouldBe listOf("Ch 2.cbz")
        check() shouldBe false

        fixture.files.onWrite = {}
        place = Storage("", "/.local")
        work.change { it.copy(phase = Phase.LOST) }
        check() shouldBe true
        run() shouldBe End.DONE
        state.done shouldBe 2
    }

    @Test
    fun `one that doesn't fit is left out and the rest goes on`() {
        fixture.putCbz("Ch 1.cbz")
        fixture.putCbz("Ch 2.cbz", oldChapter + ("006.jpg" to ByteArray(9000)))
        fixture.putFolder("Ch 3")
        fixture.files.free = zip(oldChapter).size + SPARE_BYTES
        val _ = check()

        run() shouldBe End.DONE

        state.done shouldBe 2
        state.failed.map { it.chapter.name to it.reason } shouldBe listOf("Ch 2.cbz" to Reason.SPACE)
        work.change { it.copy(phase = Phase.ASK, failed = it.failed.map { item -> item.copy(mangaId = 7) }) }
        line() shouldBe OldMusicLine.Failed(1)
        line(hidden = setOf(7)) shouldBe null
        work.change { it.copy(failed = it.failed.map { item -> item.copy(seen = true) }) }
        line() shouldBe null
    }

    @Test
    fun `chapters moved meanwhile are looked for again`() {
        fixture.putFolder("Ch 1")
        fixture.putFolder("Ch 2")
        val _ = check()
        val moved = storage.dir(SERIES)!!.children.remove("Ch 2")!!
        storage.mkdirs("/Src/Renamed").children["Ch 2"] = moved

        run() shouldBe End.DONE

        state.done shouldBe 3
        ("bgm.json" in storage.names("/Src/Renamed/Ch 2")) shouldBe false
    }
}
