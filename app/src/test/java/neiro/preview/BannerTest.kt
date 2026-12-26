package neiro.preview

import eu.kanade.tachiyomi.data.coil.ChapterThumbnailImage
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class BannerTest {

    @Test
    fun `one that failed offline is asked for again once online, a dead one is not`() {
        val dead = ChapterThumbnailImage(1, "dead")
        val offline = ChapterThumbnailImage(1, "offline")
        Banner.isThere(1, "dead") shouldBe true
        Banner.failed(dead, offline = false)
        Banner.failed(offline, offline = true)
        Banner.isThere(1, "dead") shouldBe false
        Banner.isThere(1, "offline") shouldBe false
        listOf(dead, offline).forEach(Banner::online)
        Banner.isThere(1, "dead") shouldBe false
        Banner.isThere(1, "offline") shouldBe true
        Banner.isThere(1, null) shouldBe false
    }
}
