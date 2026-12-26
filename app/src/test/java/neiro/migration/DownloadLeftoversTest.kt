package neiro.migration

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import neiro.downloads.CheckedMoveFs
import neiro.downloads.FakeStorage
import neiro.downloads.FolderRef
import neiro.downloads.Place
import org.junit.jupiter.api.Test

class DownloadLeftoversTest {

    @Test
    fun `leftover names are told apart`() {
        Leftover.of(".neiro-moving-Ch 1.cbz") shouldBe Leftover.Moving
        Leftover.of(".neiro-moving-Ch 1 (2).cbz") shouldBe Leftover.Moving
        Leftover.of(".neiro-copying-Ch 1.cbz") shouldBe Leftover.Copying
        Leftover.of(".neiro-replaced-Ch 1") shouldBe Leftover.Replaced("Ch 1")
        Leftover.of(".neiro-moved-Ch 1.cbz") shouldBe Leftover.Moved("Ch 1.cbz")
        Leftover.of(".neiro-movedto-Ch 1.cbz") shouldBe Leftover.MovedNote("Ch 1.cbz")
        Leftover.of(".neiro-batch-1") shouldBe Leftover.Batch
        Leftover.of(".neiro-batch-") shouldBe null
        Leftover.of(".neiro-origin") shouldBe null
        Leftover.of(".neiro-replaced-") shouldBe null
        Leftover.of("Ch 1.cbz") shouldBe null
        Leftover.of(".nomedia") shouldBe null
    }

    @Test
    fun `a moving file takes its name when free, else goes home, else shows up under a free name`() {
        movingSteps(finalFree = true, sourceWhole = false, originFree = true) shouldBe
            listOf(MovingStep.PLACE, MovingStep.RETURN, MovingStep.VISIBLE)
        movingSteps(finalFree = false, sourceWhole = false, originFree = true) shouldBe
            listOf(MovingStep.RETURN, MovingStep.VISIBLE)
    }

    @Test
    fun `a moving file with nowhere to go is never left hidden`() {
        // Origin gone
        movingSteps(finalFree = false, sourceWhole = false, originFree = null) shouldBe listOf(MovingStep.VISIBLE)
        // Its own name taken at home too
        movingSteps(finalFree = false, sourceWhole = false, originFree = false) shouldBe listOf(MovingStep.VISIBLE)
        movingSteps(finalFree = true, sourceWhole = false, originFree = null) shouldBe
            listOf(MovingStep.PLACE, MovingStep.VISIBLE)
    }

    @Test
    fun `a copy whose source is whole at home is dropped, whatever else is free`() {
        movingSteps(finalFree = true, sourceWhole = true, originFree = false) shouldBe listOf(MovingStep.DROP)
        movingSteps(finalFree = false, sourceWhole = true, originFree = false) shouldBe listOf(MovingStep.DROP)
    }

    @Test
    fun `a copy set aside is deleted only when its exact name is back`() {
        asideAction(exactPresent = true) shouldBe LeftoverAction.DELETE
        asideAction(exactPresent = false) shouldBe LeftoverAction.RESTORE
        // Folder not listed: nothing is decided
        asideAction(exactPresent = null) shouldBe LeftoverAction.LEAVE
    }

    @Test
    fun `a moved source goes only once its copy arrived`() {
        movedAction(arrived = true, nameFree = false) shouldBe LeftoverAction.DELETE
        movedAction(arrived = true, nameFree = true) shouldBe LeftoverAction.DELETE
        movedAction(arrived = false, nameFree = true) shouldBe LeftoverAction.RESTORE
        movedAction(arrived = false, nameFree = false) shouldBe LeftoverAction.LEAVE
        movedAction(arrived = null, nameFree = true) shouldBe LeftoverAction.LEAVE
        movedAction(arrived = false, nameFree = null) shouldBe LeftoverAction.LEAVE
    }

    @Test
    fun `a moving folder is empty only on a real listing with nothing but its note`() {
        holderEmpty(emptyList()) shouldBe true
        holderEmpty(listOf(".neiro-origin")) shouldBe true
        holderEmpty(listOf(".neiro-origin", "Ch 1.cbz")) shouldBe false
        holderEmpty(listOf(".neiro-copying-Ch 1.cbz")) shouldBe false
        holderEmpty(null) shouldBe false
    }

    @Test
    fun `the notes keep what recovery needs`() {
        val note = MovingNote("content://tree/primary%3ANeiro/document/x", "Ch 1 (old).cbz", "Ch 1.cbz")
        MovingNote.decode(note.encode()) shouldBe note
        MovingNote.decode("not json") shouldBe null
        MovingNote.decode("") shouldBe null
        val moved = MovedNote(listOf(MovedPlace("file:///a", "Ch 1.cbz"), MovedPlace("file:///b", "Ch 01.cbz")))
        MovedNote.decode(moved.encode()) shouldBe moved
        MovedNote.decode("{}") shouldBe null
    }

    @Test
    fun `a batch note reads back as written`() {
        val note = BatchNote("content://x/tree/a", listOf(BatchEntry("a.cbz", "b.cbz", 1234), BatchEntry("c", "d")))
        BatchNote.decode(note.encode()) shouldBe note
        BatchNote.decode("{") shouldBe null
    }

    private val raw = FakeStorage()

    private fun walk(settle: (Place) -> Unit = {}) = runBlocking {
        walkLeftovers(CheckedMoveFs(raw), "/Source", { FolderRef("Source", it) }) { settle(it) }
    }

    @Test
    fun `a walk settles the folders holding leftovers, and is whole once they left`() {
        raw.putFile("/Source/One", "Ch 1.cbz", ByteArray(1))
        raw.putFile("/Source/Two", ".neiro-copying-Ch 1.cbz", ByteArray(1))
        val settled = mutableListOf<String>()
        walk { settled += it.ref.series } shouldBe false
        walk { place ->
            settled += place.ref.series
            raw.dir(place.uri)!!.children.clear()
        } shouldBe true
        settled shouldBe listOf("Two", "Two")
        walk { settled += it.ref.series } shouldBe true
        settled.size shouldBe 2
    }

    @Test
    fun `a walk that couldn't list a folder isn't whole`() {
        raw.putFile("/Source/One", "Ch 1.cbz", ByteArray(1))
        raw.failList["/Source/One"] = 5
        walk() shouldBe false
        raw.failList.clear()
        raw.failList["/Source"] = 5
        walk() shouldBe false
        raw.failList.clear()
        walk() shouldBe true
    }
}
