package neiro.uploads

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class ReaderUploadsTest {

    @Test
    fun `another upload opens at the same share of the chapter`() {
        ReaderUploads.landing(page = 10, pages = 20, count = 60, own = 0) shouldBe 30
        ReaderUploads.landing(page = 5, pages = 20, count = 10, own = 0) shouldBe 2
        // The last page marks it read: only from the last page
        ReaderUploads.landing(page = 18, pages = 20, count = 4, own = 0) shouldBe 2
        ReaderUploads.landing(page = 19, pages = 20, count = 4, own = 0) shouldBe 3
        // From the start, its own place
        ReaderUploads.landing(page = 0, pages = 20, count = 30, own = 12) shouldBe 12
        ReaderUploads.landing(page = 0, pages = 0, count = 30, own = 99) shouldBe 28
        ReaderUploads.landing(page = 3, pages = 5, count = 1, own = 0) shouldBe 0
    }
}
