package neiro.downloads

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class CheckedMoveFsTest {

    private val raw = FakeStorage()
    private val dir = "/Src/New"

    private fun file(name: String, text: String = name) = raw.putFile(dir, name, text.encodeToByteArray())

    private fun text(name: String) = (
        raw.dir(
            dir,
        )?.children?.get(name) as? FakeStorage.Entry.File
        )?.data?.decodeToString()

    /** A batch that has listed [dir] once, as a plan does. */
    private fun batch(): MoveFs = CheckedMoveFs(raw).batch().also { it.list(dir) }

    @Test
    fun `a rename onto a name differing only in case is refused, the batch knowing it from its listing`() {
        raw.probeExactCase = true
        raw.replaceOnRename = true
        file("Ch 1.cbz", "theirs")
        file("x")
        val fs = batch()
        fs.rename(dir, "x", "ch 1.cbz") shouldBe false
        text("Ch 1.cbz") shouldBe "theirs"
        text("x") shouldBe "x"
    }

    @Test
    fun `a name the batch gave is taken for its later steps, though the probe matches case`() {
        raw.probeExactCase = true
        raw.replaceOnRename = true
        file("a")
        file("b")
        val fs = batch()
        fs.rename(dir, "a", "Ch 2.cbz") shouldBe true
        fs.rename(dir, "b", "CH 2.CBZ") shouldBe false
        text("Ch 2.cbz") shouldBe "a"
        text("b") shouldBe "b"
    }

    @Test
    fun `a name another app took after the listing is found by the probe`() {
        raw.replaceOnRename = true
        file("x")
        val fs = batch()
        file("CH 3.cbz", "theirs")
        fs.rename(dir, "x", "Ch 3.cbz") shouldBe false
        text("CH 3.cbz") shouldBe "theirs"
    }

    @Test
    fun `a name another app took in another case, where the probe matches case, lands deduped and is undone`() {
        raw.probeExactCase = true
        file("x")
        val fs = batch()
        file("CH 4.cbz", "theirs")
        fs.rename(dir, "x", "Ch 4.cbz") shouldBe false
        text("CH 4.cbz") shouldBe "theirs"
        text("x") shouldBe "x"
        // Once something unexpected happened there, the folder is listed again for the next check
        file("y")
        fs.rename(dir, "y", "ch 4.CBZ") shouldBe false
        text("y") shouldBe "y"
    }

    @Test
    fun `a name another app freed after the listing is listed again and used`() {
        raw.probeExactCase = true
        file("Ch 5.cbz", "theirs")
        file("x")
        val fs = batch()
        raw.dir(dir)!!.children.remove("Ch 5.cbz")
        fs.rename(dir, "x", "ch 5.cbz") shouldBe true
        text("ch 5.cbz") shouldBe "x"
        raw.lists[dir] shouldBe 2
    }

    @Test
    fun `a copy is checked by the copy's own size, not a listing`() {
        file("x", "0123456789")
        raw.mkdirs("/Card/New")
        val fs = batch()
        fs.list("/Card/New")
        fs.copy(dir, "x", "/Card/New", "x copy") shouldBe true
        fs.copy(dir, "x", "/Card/New", "X COPY") shouldBe false
        raw.lists[dir] shouldBe 1
        raw.lists["/Card/New"] shouldBe 1
    }

    @Test
    fun `a listing read while other entries of the batch add names keeps those names`() {
        val known = KnownNames(raw)
        // Another entry's rename lands while the listing is read, which may predate it
        val since = known.listing()
        known.added(dir, "Row 1")
        known.listed(dir, Listing.Listed(listOf(Node("a", false, 1))), since)
        known.has(dir, "ROW 1") shouldBe true
        known.has(dir, "A") shouldBe true
        // Once no listing is under way, a later one is taken as it is
        known.listed(dir, Listing.Listed(emptyList()), known.listing())
        known.has(dir, "row 1") shouldBe false
        // A listing that fails forgets the folder
        known.listed(dir, Listing.Failed, known.listing())
        known.has(dir, "a") shouldBe null
    }
}
