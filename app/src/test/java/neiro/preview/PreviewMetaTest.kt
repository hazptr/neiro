package neiro.preview

import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class PreviewMetaTest {

    @Test
    fun `a series without preview members stores nothing`() {
        val manga = SManga.create().apply {
            title = "The Lighthouse Keeper"
            genre = "Drama, Mystery"
        }
        MangaMeta.of(manga).isEmpty shouldBe true
    }

    @Test
    fun `series facts keep what the contract allows`() {
        val manga = SManga.create().apply {
            title = "The Lighthouse Keeper"
            altTitles = listOf(" Toudaimori ", "toudaimori", "The Lighthouse Keeper", "")
            language = "en"
            originalLanguage = "ja"
            contentRating = SManga.ContentRating.SUGGESTIVE
            rating = SManga.Rating(8.7, 10, 120)
            links = listOf(SManga.Link("Official", "https://example.test/x"), SManga.Link("Bad", "ftp://x"))
            trackers = mapOf("anilist" to "30002", "" to "1")
        }
        val meta = MangaMeta.of(manga)
        meta.altTitles shouldBe listOf("Toudaimori")
        meta.originalLanguage shouldBe "ja"
        meta.isEmpty shouldBe false
        meta.shownContentRating shouldBe "SUGGESTIVE"
        meta.shownRating shouldBe MangaMeta.Rating(8.7, 10, 120)
        meta.links shouldBe listOf(MangaMeta.Link("Official", "https://example.test/x"))
        meta.trackers shouldBe mapOf("anilist" to "30002")
    }

    @Test
    fun `a percentile score shows on a scale of ten`() {
        val manga = SManga.create().apply {
            title = "x"
            score = 87
        }
        MangaMeta.of(manga).shownRating shouldBe MangaMeta.Rating(8.7, 10)
    }

    @Test
    fun `out-of-range ratings are dropped`() {
        val manga = SManga.create().apply {
            title = "x"
            rating = SManga.Rating(11.0, 10)
        }
        MangaMeta.of(manga).rating shouldBe null
    }

    @Test
    fun `chapter facts and mixed languages`() {
        val chapter = SChapter.create().apply {
            name = "Ch.31"
            url = "/c/31"
            scanlators = listOf("Relay Scans", " ", "Relay Scans")
            language = "es-419"
            locked = true
            note = " Premium "
        }
        val meta = ChapterMeta.of(chapter)
        meta shouldBe
            ChapterMeta(scanlators = listOf("Relay Scans"), language = "es-419", locked = true, note = "Premium")
        ChapterMetas(mapOf(1L to meta, 2L to meta.copy(language = "en"))).mixedLanguages shouldBe true
        ChapterMetas(mapOf(1L to meta, 2L to meta)).mixedLanguages shouldBe false
        ChapterMeta.of(SChapter.create().apply { name = "x" }).isEmpty shouldBe true
    }

    @Test
    fun `display name adds volume and number unless the name has them`() {
        fun name(name: String, volume: String?, number: String?) =
            chapterDisplayName(name, volume, number, volume?.let { "Vol.$it" }, number?.let { "Ch.$it" })
        name("The Last Light", "5", "48") shouldBe "Vol.5 Ch.48 – The Last Light"
        name("Vol.11 Ch.97 - Love, Love, Chainsaw.", "11", "97") shouldBe "Vol.11 Ch.97 - Love, Love, Chainsaw."
        name("Chapter 048", null, "48") shouldBe "Chapter 048"
        name("Ch.48.5 Extra", null, "48") shouldBe "Ch.48 – Ch.48.5 Extra"
        name("Cap.31 - Órbita", null, "31") shouldBe "Cap.31 - Órbita"
        name("Orbit", null, "31") shouldBe "Ch.31 – Orbit"
        name("Volume 2 Chapter 3", "2", "3") shouldBe "Volume 2 Chapter 3"
        name("Chapter 3", "2", "3") shouldBe "Chapter 3"
        name("Extras", "2", null) shouldBe "Vol.2 – Extras"
        name("Plain", null, null) shouldBe "Plain"
        name("", "1", "1") shouldBe "Vol.1 Ch.1"
    }
}
