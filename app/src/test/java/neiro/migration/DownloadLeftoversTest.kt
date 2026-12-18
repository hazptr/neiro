package neiro.migration

import io.kotest.matchers.shouldBe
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
        // Keep new before these names staged the chapter itself
        Leftover.of(".neiro-staged-Ch 1.cbz") shouldBe Leftover.Staged("Ch 1.cbz")
        Leftover.of(".neiro-batch-1") shouldBe Leftover.Batch
        Leftover.of(".neiro-batch-") shouldBe null
        Leftover.of(".neiro-origin") shouldBe null
        Leftover.of(".neiro-replaced-") shouldBe null
        Leftover.of("Ch 1.cbz") shouldBe null
        Leftover.of(".nomedia") shouldBe null
    }

    @Test
    fun `copy temps from before these names are unfinished copies`() {
        Leftover.of(".neiro-Ch 1.cbz.copy") shouldBe Leftover.Copying
        Leftover.of(".neiro-Ch 1.copy (2)") shouldBe Leftover.Copying
        Leftover.of(".neiro-Ch 1.copy.cbz") shouldBe null
        Leftover.of("Ch 1.copy") shouldBe null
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
    fun `a folder copy is whole with as many files of the same total size`() {
        copyComplete(Tally(12, 4_000_000), Tally(12, 4_000_000)) shouldBe true
        // Names may differ (SAF renames .jpeg to .jpg); only count and size are compared
        copyComplete(Tally(12, 4_000_000), Tally(11, 4_000_000)) shouldBe false
        copyComplete(Tally(12, 4_000_000), Tally(12, 3_999_999)) shouldBe false
        copyComplete(Tally(0, 0), Tally(0, 0)) shouldBe false
        // A listing failed or a size is unknown
        copyComplete(null, Tally(12, 4_000_000)) shouldBe false
        copyComplete(Tally(12, 4_000_000), null) shouldBe false
    }

    @Test
    fun `an empty file in a downloaded folder doesn't stop its copy`() {
        // A reader's .nomedia next to the pages
        val source = tallyOf(listOf(0L, 120_000L, 98_000L), emptyList())
        source shouldBe Tally(3, 218_000)
        copyComplete(source, tallyOf(listOf(98_000L, 0L, 120_000L), emptyList())) shouldBe true
        copyComplete(source, tallyOf(listOf(98_000L, 120_000L), emptyList())) shouldBe false
        copiedSizeOk(copied = 0, source = 0, inFolder = true) shouldBe true
        copiedSizeOk(copied = 0, source = 120_000, inFolder = true) shouldBe false
        // A file on its own still needs a known, non-zero length
        copiedSizeOk(copied = 0, source = 0, inFolder = false) shouldBe false
        copiedSizeOk(copied = 120_000, source = 120_000, inFolder = false) shouldBe true
    }

    @Test
    fun `a tally with an unknown size or folder is unknown`() {
        tallyOf(listOf(-1L, 100L), emptyList()) shouldBe null
        tallyOf(listOf(100L), listOf(Tally(2, 50), null)) shouldBe null
        tallyOf(listOf(100L), listOf(Tally(2, 50))) shouldBe Tally(3, 150)
        tallyOf(emptyList(), emptyList()) shouldBe Tally(0, 0)
    }

    @Test
    fun `folders inside the Local folder are told from the others by uri`() {
        val tree = "content://com.android.externalstorage.documents/tree/primary%3ANeiro"
        val local = "$tree/document/primary%3ANeiro%2Flocal"
        underFolder(local, local) shouldBe true
        underFolder("$local%2FSeries", local) shouldBe true
        underFolder("$local%2fSeries", local) shouldBe true
        underFolder(local.replace("local", "downloads") + "%2FSource%2FSeries", local) shouldBe false
        // Another folder whose name starts the same
        underFolder("${local}2%2FSeries", local) shouldBe false
        underFolder("file:///storage/Neiro/local/Series", "file:///storage/Neiro/local") shouldBe true
        underFolder("file:///storage/Neiro/localx/Series", "file:///storage/Neiro/local") shouldBe false
    }

    @Test
    fun `unknown lengths are never the same`() {
        sameSize(100, 100) shouldBe true
        sameSize(100, 99) shouldBe false
        sameSize(-1, -1) shouldBe false
        sameSize(0, 0) shouldBe false
    }

    @Test
    fun `a name another file holds in another case blocks a replace`() {
        caseClash(listOf("Ch 1.cbz", "Ch 2.cbz"), "Ch 1.cbz", blockingName = "Ch 1.cbz") shouldBe false
        caseClash(listOf("Ch 1.cbz", "ch 1.cbz"), "Ch 1.cbz", blockingName = "Ch 1.cbz") shouldBe true
        caseClash(listOf("ch 1.cbz"), "Ch 1.cbz", blockingName = null) shouldBe true
        caseClash(listOf("CH 1.cbz"), "Ch 1.cbz", blockingName = "CH 1.cbz") shouldBe false
    }

    @Test
    fun `the notes keep what recovery needs`() {
        val note = MovingNote("content://tree/primary%3ANeiro/document/x", "Ch 1 (old).cbz", "Ch 1.cbz")
        MovingNote.decode(note.encode()) shouldBe note
        MovingNote.decode("not json") shouldBe null
        MovingNote.decode("") shouldBe null
        val moved = MovedNote(listOf(Place("file:///a", "Ch 1.cbz"), Place("file:///b", "Ch 01.cbz")))
        MovedNote.decode(moved.encode()) shouldBe moved
        MovedNote.decode("{}") shouldBe null
    }

    @Test
    fun `a batch takes files whose names can't be mistaken while it is in flight`() {
        val entries = listOf(
            BatchEntry("Episode 1.cbz", "Webtoon_Chapter 1.cbz"),
            // Its original name is a name the new entry's chapters use
            BatchEntry("Chapter 2.cbz", "Webtoon_Chapter 2.cbz"),
            // Its final name is taken there (ignoring case)
            BatchEntry("Episode 3.cbz", "Webtoon_Chapter 3.cbz"),
            // Its original name is there
            BatchEntry("Episode 4.cbz", "Webtoon_Chapter 4.cbz"),
            // Same final name as the first
            BatchEntry("Episode 1b.cbz", "webtoon_chapter 1.cbz"),
            // Its final name is another's original name
            BatchEntry("Episode 6.cbz", "Episode 1.cbz"),
            // Nothing to rename
            BatchEntry("Episode 7.cbz", "EPISODE 7.cbz"),
            BatchEntry(".neiro-moving-x", "Webtoon_Chapter 8.cbz"),
            BatchEntry("Episode 9", "Webtoon_Chapter 9"),
        )
        batchable(
            entries,
            taken = listOf("WEBTOON_CHAPTER 3.cbz", "episode 4.cbz", ".nomedia"),
            // The new entry's chapters own the final names too
            reserved = listOf("Chapter 2.cbz", "Chapter 2", "Webtoon_Chapter 1.cbz", "Webtoon_Chapter 9"),
        ) shouldBe listOf(true, false, false, false, false, false, false, false, true)
    }

    @Test
    fun `a batch note reads back as written`() {
        val note = BatchNote("content://x/tree/a", listOf(BatchEntry("a.cbz", "b.cbz", 1234), BatchEntry("c", "d")))
        BatchNote.decode(note.encode()) shouldBe note
        BatchNote.decode("{") shouldBe null
    }
}
