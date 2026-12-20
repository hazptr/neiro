package neiro.migration

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import neiro.downloads.CheckedMoveFs
import neiro.downloads.FakeStorage
import neiro.downloads.collisionKey
import org.junit.jupiter.api.Test

/** What Neiro up to 0.21.3.36 left in a folder, settled after an upgrade. */
class LegacyLeftoversTest {

    private val raw = FakeStorage()
    private val o = "/Src/Old"
    private val t = "/Src/New"
    private var chapters: Set<String>? = emptySet()
    private val legacy = LegacyLeftovers(CheckedMoveFs(raw)) { chapters }

    init {
        raw.mkdirs(o)
        raw.mkdirs(t)
    }

    private fun text(folder: String, name: String) =
        (raw.dir(folder)?.children?.get(name) as? FakeStorage.Entry.File)?.data?.decodeToString()

    private fun batch(vararg entries: BatchEntry) =
        raw.putFile(t, ".neiro-batch-1", BatchNote(o, entries.toList()).encode().encodeToByteArray())

    private fun recover(folder: String = t) = runBlocking { legacy.recover(folder) }

    @Test
    fun `a released batch's file still under its own name takes its final name`() {
        raw.putFile(t, "Ch 1.cbz", "one".encodeToByteArray())
        raw.putFile(t, "Ch 9.cbz", "foreign!".encodeToByteArray())
        batch(BatchEntry("Ch 1.cbz", "Chapter 1.cbz", 3), BatchEntry("Ch 9.cbz", "Chapter 9.cbz", 3))
        recover()
        text(t, "Chapter 1.cbz") shouldBe "one"
        // Another size: not the file that moved
        text(t, "Ch 9.cbz") shouldBe "foreign!"
        raw.names(t).any { it.startsWith(".neiro-batch") } shouldBe false
    }

    @Test
    fun `the file in the target is the one that moved, whatever the origin holds now`() {
        raw.putFile(t, "Ch 1.cbz", "moved".encodeToByteArray())
        raw.putFile(o, "Ch 1.cbz", "downloaded again".encodeToByteArray())
        batch(BatchEntry("Ch 1.cbz", "Chapter 1.cbz", 5))
        recover()
        text(t, "Chapter 1.cbz") shouldBe "moved"
        text(o, "Ch 1.cbz") shouldBe "downloaded again"
    }

    @Test
    fun `a folder of a released batch named like one of the series' chapters stays where it is`() {
        raw.putFolder(t, "Ch 2", mapOf("1.jpg" to "x".encodeToByteArray()))
        raw.putFolder(t, "Ch 3", mapOf("1.jpg" to "y".encodeToByteArray()))
        chapters = setOf(collisionKey("Ch 2"))
        batch(BatchEntry("Ch 2", "Chapter 2"), BatchEntry("Ch 3", "Chapter 3"))
        recover()
        raw.names(t).toSet() shouldBe setOf("Ch 2", "Chapter 3")
        // The series unknown: no folder entry is taken for the moved one
        raw.putFolder(t, "Ch 4", mapOf("1.jpg" to "z".encodeToByteArray()))
        chapters = null
        batch(BatchEntry("Ch 4", "Chapter 4"))
        recover()
        raw.names(t).contains("Ch 4") shouldBe true
    }

    @Test
    fun `a released batch's file goes back when its final name is taken, else stays and the note goes`() {
        raw.putFile(t, "Ch 1.cbz", "one".encodeToByteArray())
        raw.putFile(t, "Chapter 1.cbz", "theirs".encodeToByteArray())
        raw.putFile(t, "Ch 2.cbz", "two".encodeToByteArray())
        raw.putFile(t, "Chapter 2.cbz", "theirs".encodeToByteArray())
        raw.putFile(o, "Ch 2.cbz", "back home".encodeToByteArray())
        batch(BatchEntry("Ch 1.cbz", "Chapter 1.cbz", 3), BatchEntry("Ch 2.cbz", "Chapter 2.cbz", 3))
        recover()
        text(o, "Ch 1.cbz") shouldBe "one"
        text(t, "Ch 2.cbz") shouldBe "two"
        raw.names(t).any { it.startsWith(".neiro-batch") } shouldBe false
    }

    @Test
    fun `a moved source goes only once a copy as large as it arrived`() {
        raw.putFile(o, ".neiro-moved-Ch 1.cbz", "source".encodeToByteArray())
        raw.putFile(
            o,
            ".neiro-movedto-Ch 1.cbz",
            MovedNote(listOf(MovedPlace(t, "Ch 1.cbz"))).encode().encodeToByteArray(),
        )
        // A cut-short copy: the source stays hidden for now, its name being free it goes back
        raw.putFile(t, "Ch 1.cbz", "sou".encodeToByteArray())
        recover(o)
        text(o, "Ch 1.cbz") shouldBe "source"
        raw.names(o).any { it.startsWith(".neiro-") } shouldBe false

        raw.putFile(o, ".neiro-moved-Ch 2.cbz", "whole".encodeToByteArray())
        raw.putFile(
            o,
            ".neiro-movedto-Ch 2.cbz",
            MovedNote(listOf(MovedPlace(t, "Ch 2.cbz"))).encode().encodeToByteArray(),
        )
        raw.putFile(t, "Ch 2.cbz", "whole".encodeToByteArray())
        recover(o)
        raw.names(o).any { it.contains("Ch 2") } shouldBe false
        text(t, "Ch 2.cbz") shouldBe "whole"
    }

    @Test
    fun `a moving folder's file takes its final name, or is dropped when its source is whole at home`() {
        raw.putFolder(t, ".neiro-moving-Chapter 1.cbz", emptyMap())
        raw.putFile(
            "$t/.neiro-moving-Chapter 1.cbz",
            ".neiro-origin",
            MovingNote(o, "Ch 1.cbz", "Chapter 1.cbz").encode().encodeToByteArray(),
        )
        raw.putFile("$t/.neiro-moving-Chapter 1.cbz", "Ch 1.cbz", "one".encodeToByteArray())
        recover()
        text(t, "Chapter 1.cbz") shouldBe "one"
        raw.names(t).any { it.startsWith(".neiro-") } shouldBe false

        raw.putFolder(t, ".neiro-moving-Chapter 2.cbz", emptyMap())
        raw.putFile(
            "$t/.neiro-moving-Chapter 2.cbz",
            ".neiro-origin",
            MovingNote(o, "Ch 2.cbz", "Chapter 2.cbz").encode().encodeToByteArray(),
        )
        raw.putFile("$t/.neiro-moving-Chapter 2.cbz", "Ch 2.cbz", "two".encodeToByteArray())
        raw.putFile(o, "Ch 2.cbz", "two".encodeToByteArray())
        recover()
        raw.names(t).any { it.contains("Chapter 2") } shouldBe false
        text(o, "Ch 2.cbz") shouldBe "two"
    }

    @Test
    fun `unfinished copies go, a set-aside copy goes once its name is back or else returns`() {
        raw.putFile(t, ".neiro-copying-Ch 1.cbz", "part".encodeToByteArray())
        raw.putFile(t, ".neiro-replaced-Ch 2.cbz", "old two".encodeToByteArray())
        raw.putFile(t, "Ch 2.cbz", "new two".encodeToByteArray())
        raw.putFile(t, ".neiro-replaced-Ch 3.cbz", "old three".encodeToByteArray())
        recover()
        raw.names(t).toSet() shouldBe setOf("Ch 2.cbz", "Ch 3.cbz")
        text(t, "Ch 2.cbz") shouldBe "new two"
        text(t, "Ch 3.cbz") shouldBe "old three"
    }
}
