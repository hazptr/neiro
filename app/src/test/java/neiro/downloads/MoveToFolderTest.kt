package neiro.downloads

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class MoveToFolderTest {

    @TempDir
    lateinit var dir: File

    private val storage = FakeStorage().apply { otherVolumes += TARGET }
    private var space: Long? = null
    private var switched = false
    private val locked = ArrayList<FolderKey>()
    private val shares = ArrayList<Float>()

    /** The app as it starts, with what its record kept. */
    private fun mover() = MoveToFolder(
        raw = storage,
        record = MoveRecord(File(dir, "move")),
        folder = { _, block -> block() },
        folders = { keys, block ->
            locked += keys
            block()
        },
        freeSpace = { space },
        onShare = { shares += it },
    )

    private fun move(mover: MoveToFolder = mover(), target: String = TARGET, between: () -> Unit = {}) = runBlocking {
        if (!switched) {
            mover.copy(OWN, target)
            between()
            mover.finish(OWN, target) { switched = true }
        }
        mover.clear(OWN, target)
    }

    private fun own() = storage.snapshot(OWN)

    /** What the folder holds, by the path under it. */
    private fun moved(target: String = TARGET) =
        storage.snapshot(target).filterKeys { !it.endsWith("/") }.mapKeys { it.key.removePrefix("$target/") }

    private fun pages(text: String) = mapOf("001.jpg" to "$text 1".toByteArray(), "002.jpg" to "$text 2".toByteArray())

    @BeforeEach
    fun setUp() {
        storage.putFolder("$OWN/Src/One", "Ch 1", pages("a"))
        storage.putFile("$OWN/Src/One", "Ch 2.cbz", "archive".toByteArray())
        storage.putFolder("$OWN/Other/Two", "Ch 1", pages("b"))
        val _ = storage.mkdirs(TARGET)
    }

    private val all = mapOf(
        "Src/One/Ch 1/001.jpg" to "a 1",
        "Src/One/Ch 1/002.jpg" to "a 2",
        "Src/One/Ch 2.cbz" to "archive",
        "Other/Two/Ch 1/001.jpg" to "b 1",
        "Other/Two/Ch 1/002.jpg" to "b 2",
    )

    @Test
    fun `everything moves, and nothing is left behind`() {
        storage.putFolder("$OWN/Src/One", "Ch 3_tmp", pages("half"))
        move()
        moved() shouldBe all
        own().keys.shouldBeEmpty()
        shares.last() shouldBe 1f
        locked.map { it.source }.toSet() shouldBe setOf("Src", "Other")
        File(dir, "move").exists() shouldBe false
    }

    @Test
    fun `with nothing downloaded there is nothing to do`() {
        storage.dir(OWN)!!.children.clear()
        move()
        switched shouldBe true
        moved() shouldBe emptyMap()
    }

    @Test
    fun `stopped at any step, every download is whole where the app looks, and the next start ends it`() {
        val before = own()
        var step = 0
        while (true) {
            storage.root.children.clear()
            switched = false
            File(dir, "move").delete()
            setUp()
            storage.crashAt = storage.ops + step
            val isOver = try {
                move()
                true
            } catch (_: Crash) {
                false
            }
            storage.crashAt = Int.MAX_VALUE
            storage.powerCut()
            if (switched) moved() shouldBe all else own() shouldBe before
            move()
            moved() shouldBe all
            own().keys.shouldBeEmpty()
            if (isOver) break
            step++
        }
        (step > 20) shouldBe true
    }

    @Test
    fun `what the folder has already stays, whichever form it is in`() {
        storage.putFolder("$TARGET/Src/One", "ch 2", pages("theirs"))
        storage.putFile("$TARGET/Src/One", "Ch 9.cbz", "theirs".toByteArray())
        move()
        moved() shouldBe all - "Src/One/Ch 2.cbz" + mapOf(
            "Src/One/ch 2/001.jpg" to "theirs 1",
            "Src/One/ch 2/002.jpg" to "theirs 2",
            "Src/One/Ch 9.cbz" to "theirs",
        )
    }

    @Test
    fun `an empty chapter in the folder doesn't stand in for a downloaded one`() {
        val _ = storage.mkdirs("$TARGET/Src/One/Ch 1")
        storage.putFile("$TARGET/Src/One", "Ch 2.cbz", ByteArray(0))
        move()
        moved() shouldBe all
    }

    @Test
    fun `what changes meanwhile is followed`() {
        move(
            between = {
                val one = storage.dir("$OWN/Src/One")!!
                one.children.remove("Ch 1")
                storage.putFile("$OWN/Src/One", "Ch 2.cbz", "with music".toByteArray())
                storage.putFolder("$OWN/New/Three", "Ch 1", pages("c"))
                storage.dir(OWN)!!.children.remove("Other")
            },
        )
        moved() shouldBe mapOf(
            "Src/One/Ch 2.cbz" to "with music",
            "New/Three/Ch 1/001.jpg" to "c 1",
            "New/Three/Ch 1/002.jpg" to "c 2",
        )
        // The folder of the series deleted meanwhile isn't left empty
        storage.names(TARGET) shouldBe listOf("Src", "New")
    }

    @Test
    fun `one from just before the switch is moved too, one deleted since isn't back`() = runBlocking<Unit> {
        val mover = mover()
        mover.copy(OWN, TARGET)
        mover.finish(OWN, TARGET) {}
        storage.putFolder("$OWN/Src/One", "Ch 8", pages("late"))
        storage.dir("$TARGET/Src/One")!!.children.remove("Ch 1")
        mover.clear(OWN, TARGET)
        moved() shouldBe all - "Src/One/Ch 1/001.jpg" - "Src/One/Ch 1/002.jpg" +
            mapOf("Src/One/Ch 8/001.jpg" to "late 1", "Src/One/Ch 8/002.jpg" to "late 2")
        own().keys.shouldBeEmpty()
    }

    @Test
    fun `without room nothing is copied, and how much is missing is said`() {
        space = 0
        val before = own()
        val needed = shouldThrow<NotMovedException> { move() }.space
        needed shouldBe 100L * 1024 * 1024 + all.values.sumOf { it.length }
        moved() shouldBe emptyMap()
        own() shouldBe before
        space = Long.MAX_VALUE
        move()
        moved() shouldBe all
    }

    @Test
    fun `a folder that can't be written to or goes away leaves everything as it was`() {
        val before = own()
        storage.syncFails = { it == "002.jpg" }
        runCatching { move() }.isFailure shouldBe true
        storage.syncFails = { false }
        storage.failList["$TARGET/Src"] = 1
        shouldThrow<NotMovedException> { move() }.space shouldBe null
        switched shouldBe false
        own() shouldBe before
        move()
        moved() shouldBe all
    }

    @Test
    fun `called off, only the copies go`() = runBlocking<Unit> {
        storage.putFile("$TARGET/Src/One", "Ch 9.cbz", "theirs".toByteArray())
        storage.putFile("$TARGET/Src/One", "Ch 2.cbz", "theirs".toByteArray())
        val there = storage.snapshot(TARGET)
        val before = own()
        mover().copy(OWN, TARGET)
        (storage.snapshot(TARGET) == there) shouldBe false
        // The app was started again meanwhile
        mover().undo()
        storage.snapshot(TARGET) shouldBe there
        own() shouldBe before
    }

    @Test
    fun `with another folder picked meanwhile the copies in the first one go`() {
        runBlocking { mover().copy(OWN, TARGET) }
        val _ = storage.mkdirs("/usb/downloads")
        move(target = "/usb/downloads")
        moved("/usb/downloads") shouldBe all
        moved() shouldBe emptyMap()
    }

    @Test
    fun `with another folder picked before the app's own went, they are in that one first`() {
        runBlocking {
            val mover = mover()
            mover.copy(OWN, TARGET)
            mover.finish(OWN, TARGET) {}
        }
        // The first folder's card is out
        storage.failList[TARGET] = Int.MAX_VALUE
        val _ = storage.mkdirs(USB)
        runBlocking { mover().clear(OWN, USB) }
        moved(USB) shouldBe all
        own().keys.shouldBeEmpty()
    }

    @Test
    fun `a folder that is gone doesn't hold up the move to another one`() {
        runBlocking { mover().copy(OWN, TARGET) }
        storage.failList[TARGET] = Int.MAX_VALUE
        val _ = storage.mkdirs(USB)
        move(target = USB)
        moved(USB) shouldBe all
        own().keys.shouldBeEmpty()
    }

    /** Runs [action] once for each step it can be stopped at, from what [prepare] made; [check] sees what is left. */
    private fun atEachStep(prepare: suspend () -> Unit, action: suspend () -> Unit, check: suspend () -> Unit) {
        var step = 0
        while (true) {
            storage.root.children.clear()
            File(dir, "move").delete()
            setUp()
            runBlocking { prepare() }
            storage.crashAt = storage.ops + step
            val isOver = try {
                runBlocking { action() }
                true
            } catch (_: Crash) {
                false
            }
            storage.crashAt = Int.MAX_VALUE
            storage.powerCut()
            runBlocking { check() }
            if (isOver) break
            step++
        }
        (step > 5) shouldBe true
    }

    @Test
    fun `stopped while the app's own go, none of them is half there`() = atEachStep(
        prepare = {
            val mover = mover()
            mover.copy(OWN, TARGET)
            mover.finish(OWN, TARGET) {}
        },
        action = { mover().clear(OWN, TARGET) },
        check = {
            storage.names("$OWN/Src/One").filter { it == "Ch 1" }.forEach {
                storage.names("$OWN/Src/One/$it") shouldBe listOf("001.jpg", "002.jpg")
            }
            moved() shouldBe all
        },
    )

    @Test
    fun `one from just before the switch is never deleted without its copy, whenever the app stops`() = atEachStep(
        prepare = {
            val mover = mover()
            mover.copy(OWN, TARGET)
            mover.finish(OWN, TARGET) {}
            storage.putFolder("$OWN/Src/One", "Ch 8", pages("late"))
        },
        action = { mover().clear(OWN, TARGET) },
        check = {
            mover().clear(OWN, TARGET)
            moved() shouldBe all +
                mapOf("Src/One/Ch 8/001.jpg" to "late 1", "Src/One/Ch 8/002.jpg" to "late 2")
        },
    )

    @Test
    fun `stopped while called off, nothing of it is left in the folder, nor taken for a chapter`() {
        atEachStep(
            prepare = {
                storage.putFile("$TARGET/Src/One", "Ch 9.cbz", "theirs".toByteArray())
                mover().copy(OWN, TARGET)
            },
            action = { mover().undo() },
            check = {
                if ("Ch 1" in storage.names("$TARGET/Src/One")) {
                    storage.names("$TARGET/Src/One/Ch 1") shouldBe listOf("001.jpg", "002.jpg")
                }
                mover().undo()
                moved() shouldBe mapOf("Src/One/Ch 9.cbz" to "theirs")
                own().filterKeys { !it.endsWith("/") }.size shouldBe all.size
            },
        )
    }

    @Test
    fun `once the app's own go, calling off or starting over leaves the copies`() {
        runBlocking {
            val mover = mover()
            mover.copy(OWN, TARGET)
            mover.finish(OWN, TARGET) {}
            storage.deleteFails = { it.startsWith(".neiro") && storage.dir("$OWN/Src") == null }
            shouldThrow<NotMovedException> { mover.clear(OWN, TARGET) }
            storage.deleteFails = { false }
            storage.dir("$OWN/Src") shouldBe null
        }
        // The app was ended before it kept that it had switched
        switched = false
        move()
        moved() shouldBe all
        own().keys.shouldBeEmpty()
    }

    @Test
    fun `gone while the app's own go, the rest of them stay`() {
        runBlocking {
            val mover = mover()
            mover.copy(OWN, TARGET)
            mover.finish(OWN, TARGET) {}
        }
        storage.beforeOp = { _, folder, _, _ ->
            if (folder.startsWith(OWN)) storage.failList[TARGET] = Int.MAX_VALUE
        }
        shouldThrow<NotMovedException> { runBlocking { mover().clear(OWN, TARGET) } }
        own().values.filter { it.startsWith("b") } shouldBe listOf("b 1", "b 2")
    }

    @Test
    fun `a line of the record that was cut short is no chapter, and doesn't spoil the next`() {
        val file = File(dir, "move")
        val record = MoveRecord(file)
        record.start(TARGET)
        val entry = MoveRecord.Entry(ours = true, Identity(7))
        record.put("Src/One/Ch 1", entry)
        file.appendText("\n+\t7\t0\t0\tSrc/On")
        MoveRecord(file).put("Src/One/Ch 2", entry)
        MoveRecord(file).entries shouldBe mapOf("Src/One/Ch 1" to entry, "Src/One/Ch 2" to entry)
        MoveRecord(file).move() shouldBe setOf("Src/One/Ch 1", "Src/One/Ch 2")
        MoveRecord(file).put("Src/One/Ch 3", entry)
        val last = MoveRecord(file)
        last.target shouldBe TARGET
        last.entries.keys shouldBe setOf("Src/One/Ch 1", "Src/One/Ch 2", "Src/One/Ch 3")
        last.moved shouldBe setOf("Src/One/Ch 1", "Src/One/Ch 2")
    }

    private companion object {
        const val USB = "/usb/downloads"
        const val OWN = "/app/downloads"
        const val TARGET = "/card/downloads"
    }
}
