package neiro.preview

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter

class ChapterLanguagesTest {

    private val names = mapOf("es" to "Spanish", "es-419" to "Spanish", "en" to "English", "ja" to "Japanese")
    private val name: (String) -> String = { names[it] ?: it }

    private fun chapter(id: Long, language: String?) = Chapter.create().copy(id = id, language = language)

    @Test
    fun `a row names its language as the display says`() {
        ChapterLanguageDisplay.NAME.label("es", name) shouldBe "Spanish"
        ChapterLanguageDisplay.CODE.label("es-419", name) shouldBe "ES-419"
        ChapterLanguageDisplay.CODE.label("pt_br", name) shouldBe "PT-BR"
        ChapterLanguageDisplay.HIDDEN.label("es", name) shouldBe null
    }

    @Test
    fun `a title without a display follows the default, an unknown value reads as Name`() {
        ChapterLanguageDisplay.of("", "code") shouldBe ChapterLanguageDisplay.CODE
        ChapterLanguageDisplay.of("hidden", "code") shouldBe ChapterLanguageDisplay.HIDDEN
        ChapterLanguageDisplay.of("junk", "junk") shouldBe ChapterLanguageDisplay.NAME
        ChapterLanguageDisplay.choiceFor(ChapterLanguageDisplay.NAME, ChapterLanguageDisplay.NAME) shouldBe ""
        ChapterLanguageDisplay.choiceFor(ChapterLanguageDisplay.CODE, ChapterLanguageDisplay.NAME) shouldBe "code"
    }

    @Test
    fun `the language row shows for more than one real language, or while it hides the only one`() {
        val one = ChapterLanguageFilter.languages(
            listOf(chapter(1, "en"), chapter(2, "EN"), chapter(3, "all"), chapter(4, null), chapter(5, "und")),
        )
        one shouldBe listOf(ChapterLanguage("en", "en"))
        ChapterLanguageFilter.offered(one, emptySet()) shouldBe false
        ChapterLanguageFilter.offered(one, setOf("en")) shouldBe true
        ChapterLanguageFilter.offered(one, setOf("es")) shouldBe false

        val two = ChapterLanguageFilter.languages(listOf(chapter(1, "en"), chapter(2, "es_419"), chapter(3, "es-419")))
        // es_419 isn't a tag; es-419 is
        two shouldBe listOf(ChapterLanguage("en", "en"), ChapterLanguage("es-419", "es-419"))
        ChapterLanguageFilter.offered(two, emptySet()) shouldBe true
        ChapterLanguageFilter.offered(emptyList(), emptySet()) shouldBe false
    }

    @Test
    fun `the filter lists languages by name, with the code where names collide`() {
        val languages = listOf(
            ChapterLanguage("ja", "ja"),
            ChapterLanguage("es", "es"),
            ChapterLanguage("es-419", "es-419"),
            ChapterLanguage("en", "en"),
        )
        ChapterLanguageFilter.labels(languages, name).map { it.second } shouldBe
            listOf("English", "Japanese", "Spanish (ES)", "Spanish (ES-419)")
    }

    @Test
    fun `a hidden language's chapters go, chapters without a real language and the opened chapter stay`() {
        val chapters = listOf(
            chapter(1, "en"),
            chapter(2, "ES"),
            chapter(3, null),
            chapter(4, "all"),
            chapter(5, "es"),
            chapter(6, "ja"),
        )
        ChapterLanguageFilter.shown(chapters, setOf("es"), keepId = null) { it }.map { it.id } shouldBe
            listOf(1L, 3L, 4L, 6L)
        ChapterLanguageFilter.shown(chapters, setOf("es"), keepId = 5) { it }.map { it.id } shouldBe
            listOf(1L, 3L, 4L, 5L, 6L)
        ChapterLanguageFilter.shown(chapters, setOf("all"), keepId = null) { it } shouldBe chapters
        ChapterLanguageFilter.shown(chapters, emptySet(), keepId = null) { it } shouldBe chapters
        ChapterLanguageFilter.hides(chapter(1, " es "), setOf("es")) shouldBe true
    }
}
