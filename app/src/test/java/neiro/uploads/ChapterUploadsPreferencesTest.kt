package neiro.uploads

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class ChapterUploadsPreferencesTest {

    @Test
    fun `the title's mode and order win over the defaults`() {
        ChapterUploadsPreferences.effectiveMode("ONE_PER_CHAPTER", ChapterUploads.Mode.ALL_UPLOADS) shouldBe
            ChapterUploads.Mode.ONE_PER_CHAPTER
        ChapterUploadsPreferences.effectiveMode("", ChapterUploads.Mode.ONE_PER_CHAPTER) shouldBe
            ChapterUploads.Mode.ONE_PER_CHAPTER
        ChapterUploadsPreferences.effectiveMode("junk", ChapterUploads.Mode.ALL_UPLOADS) shouldBe
            ChapterUploads.Mode.ALL_UPLOADS
        ChapterUploadsPreferences.effectiveOrder(listOf("T"), listOf("P")) shouldBe listOf("T")
        ChapterUploadsPreferences.effectiveOrder(emptyList(), listOf("P")) shouldBe listOf("P")
    }
}
