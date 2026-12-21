package neiro.preview

import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.ui.manga.ChapterList
import io.kotest.matchers.shouldBe
import neiro.downloads.KeptRow
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ChapterStats
import tachiyomi.domain.chapter.model.ContentAccess
import tachiyomi.domain.manga.model.ExternalLink
import tachiyomi.domain.manga.model.ExtraInfo
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaStats
import tachiyomi.domain.manga.model.MangaTracker
import kotlin.time.Instant

class PreviewMetaTest {

    @Test
    fun `a series without the 1_7 members shows no facts`() {
        val manga = Manga.create().copy(title = "The Lighthouse Keeper", language = "en")
        manga.shownAltTitles shouldBe emptyList()
        manga.shownBanner shouldBe null
        manga.shownLinks shouldBe emptyList()
        manga.shownTrackers shouldBe emptyList()
        manga.shownExtraInfo shouldBe emptyList()
        manga.hasStats shouldBe false
    }

    @Test
    fun `series facts keep what the contract allows`() {
        val manga = Manga.create().copy(
            title = "The Lighthouse Keeper",
            altTitles = listOf(" Toudaimori ", "toudaimori", "The Lighthouse Keeper", ""),
            originalLanguage = "ja",
            banner = "https://example.test/banner.webp",
            externalLinks = listOf(
                ExternalLink("Official", "https://example.test/x"),
                ExternalLink("Bad", "ftp://x"),
                ExternalLink(" ", "https://example.test/y"),
                ExternalLink("Again", "https://example.test/x"),
            ),
            trackers = mapOf(MangaTracker.AniList to "30002", MangaTracker.Kitsu to " "),
            extraInfo = listOf(
                ExtraInfo(" Publisher ", " P "),
                ExtraInfo("", "no label"),
                ExtraInfo("Year", " "),
                ExtraInfo("Publisher", "P"),
                ExtraInfo("Year", "2001"),
            ),
            stats = MangaStats(views = 3),
        )
        manga.shownAltTitles shouldBe listOf("Toudaimori")
        manga.shownOriginalLanguage shouldBe "ja"
        manga.shownBanner shouldBe "https://example.test/banner.webp"
        manga.shownLinks shouldBe listOf(ExternalLink("Official", "https://example.test/x"))
        manga.shownTrackers shouldBe listOf(ExternalLink("AniList", "https://anilist.co/manga/30002"))
        manga.shownExtraInfo shouldBe listOf(ExtraInfo("Publisher", "P"), ExtraInfo("Year", "2001"))
        manga.hasStats shouldBe true
        manga.copy(banner = "content://x").shownBanner shouldBe null
        manga.copy(language = "not a tag").shownLanguage shouldBe null
    }

    @Test
    fun `rating shows as a value out of ten`() {
        ratingValue(92, java.util.Locale.US) shouldBe "9.2"
        ratingValue(90, java.util.Locale.US) shouldBe "9.0"
        ratingValue(87, java.util.Locale.GERMANY) shouldBe "8,7"
    }

    @Test
    fun `tracker pages`() {
        val urls = MangaTracker.entries.associateWith { trackerUrl(it, "42") }
        urls shouldBe mapOf(
            MangaTracker.AniList to "https://anilist.co/manga/42",
            MangaTracker.Bangumi to "https://bgm.tv/subject/42",
            MangaTracker.Comick to "https://comick.io/comic/42",
            MangaTracker.Hikka to "https://hikka.io/manga/42",
            MangaTracker.Kitsu to "https://kitsu.app/manga/42",
            MangaTracker.MangaBaka to "https://mangabaka.org/42",
            MangaTracker.MangaUpdates to "https://www.mangaupdates.com/series.html?id=42",
            MangaTracker.MyAnimeList to "https://myanimelist.net/manga/42",
            MangaTracker.Shikimori to "https://shikimori.io/mangas/42",
            MangaTracker.AnimePlanet to "https://www.anime-planet.com/manga/42",
            MangaTracker.NovelUpdates to "https://www.novelupdates.com/series/42",
        )
        trackerUrl(MangaTracker.MangaUpdates, "pb8uwds") shouldBe "https://www.mangaupdates.com/series/pb8uwds"
        trackerUrl(MangaTracker.Hikka, "some-title-1a2b") shouldBe "https://hikka.io/manga/some-title-1a2b"
        trackerUrl(MangaTracker.AniList, "1/../x") shouldBe null
        trackerUrl(MangaTracker.AniList, "1?a") shouldBe null
        trackerUrl(MangaTracker.AniList, " ") shouldBe null
        MangaTracker.entries.map { it.title } shouldBe listOf(
            "AniList", "Bangumi", "Comick", "Hikka", "Kitsu", "MangaBaka", "MangaUpdates", "MyAnimeList",
            "Shikimori", "Anime-Planet", "NovelUpdates",
        )
        // A tracker without a page Neiro can link still shows, without the tap
        Manga.create().copy(trackers = mapOf(MangaTracker.AniList to "1/2")).shownTrackers shouldBe
            listOf(ExternalLink("AniList", ""))
    }

    @Test
    fun `chapter rows read Mihon's chapter`() {
        val chapter = Chapter.create().copy(
            name = "Ch.31",
            language = "es-419",
            contentAccess = ContentAccess.Locked,
            note = " Premium ",
            stats = ChapterStats(views = 10),
            hasMusic = true,
        )
        val row = chapterRow(chapter, now = 0) { "Spanish" }
        row shouldBe ChapterRow(
            locked = true,
            unlocksAt = null,
            note = "Premium",
            languageName = "Spanish",
            volume = null,
            number = null,
            views = 10,
            likes = null,
            hasMusic = true,
        )
        // Chapter.create() leaves the numbers "nan", which means unknown
        Chapter.create().volume shouldBe Chapter.NAN
        chapterRow(Chapter.create().copy(number = "12", volume = "2"), 0) { null }.let {
            it.number shouldBe "12"
            it.volume shouldBe "2"
            it.locked shouldBe false
            it.languageName shouldBe null
        }
        chapterRow(Chapter.create().copy(language = "not a tag"), 0) { "x" }.languageName shouldBe null
    }

    @Test
    fun `scheduled chapters are locked until they unlock`() {
        val chapter = Chapter.create().copy(
            contentAccess = ContentAccess.Scheduled(Instant.fromEpochMilliseconds(2_000)),
        )
        chapterRow(chapter, 1_000) { null }.let {
            it.locked shouldBe true
            it.unlocksAt shouldBe 2_000L
        }
        chapterRow(chapter, 3_000) { null }.let {
            it.locked shouldBe false
            it.unlocksAt shouldBe null
        }
        chapterRow(chapter.copy(contentAccess = ContentAccess.Unlocked), 0) { null }.locked shouldBe false
    }

    @Test
    fun `rows show their language when the source's chapters mix languages`() {
        fun item(id: Long, language: String?) = ChapterList.Item(
            Chapter.create().copy(id = id, url = "/c/$id", language = language),
            Download.State.NOT_DOWNLOADED,
        )
        val missing = ChapterList.MissingCount("m", 2)
        val none = emptyMap<String, KeptRow>()
        ChapterLanguages.of(listOf(item(1, "en"), missing, item(2, "en")), none).shows("en", kept = false) shouldBe
            false
        ChapterLanguages.of(listOf(item(1, "en"), item(2, "es-419")), none).shows("en", kept = false) shouldBe true
        ChapterLanguages.of(listOf(item(1, "en"), item(2, null)), none).shows("en", kept = false) shouldBe false
        // "all" and the like name no language
        ChapterLanguages.of(listOf(item(1, "en"), item(2, "all"), item(3, "mul")), none)
            .shows("en", kept = false) shouldBe false
    }

    @Test
    fun `a kept row shows its language only when the source's chapters are in another`() {
        fun item(id: Long, language: String?) = ChapterList.Item(
            Chapter.create().copy(id = id, url = "/c/$id", language = language),
            Download.State.NOT_DOWNLOADED,
        )
        val kept = mapOf("/c/3" to KeptRow(origin = "Northwind"))
        // A Japanese row among English chapters: only the row says so
        ChapterLanguages.of(listOf(item(1, "en"), item(2, "en"), item(3, "ja")), kept).let {
            it.shows("en", kept = false) shouldBe false
            it.shows("ja", kept = true) shouldBe true
        }
        // An English row among English chapters says nothing
        ChapterLanguages.of(listOf(item(1, "en"), item(2, "en"), item(3, "EN")), kept)
            .shows("EN", kept = true) shouldBe false
        // Only kept rows: their own languages decide
        ChapterLanguages.of(listOf(item(3, "ja")), kept).shows("ja", kept = true) shouldBe false
    }

    @Test
    fun `a row of "all" or "und" names no language`() {
        chapterRow(Chapter.create().copy(language = "all"), 0) { "x" }.languageName shouldBe null
        chapterRow(Chapter.create().copy(language = "und"), 0) { "x" }.languageName shouldBe null
        languageTag(" pt-BR ") shouldBe "pt-BR"
        languageTag("mul") shouldBe null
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
        // Numbers Mihon read from the name itself
        name("第48話", null, "48") shouldBe "第48話"
        name("48화", null, "48") shouldBe "48화"
        name("Orbit 31", null, "31") shouldBe "Orbit 31"
        name("Orbit 131", null, "31") shouldBe "Ch.31 – Orbit 131"
        name("Orbit 31.5", null, "31") shouldBe "Ch.31 – Orbit 31.5"
    }
}
