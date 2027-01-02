package neiro.preview

import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.ui.manga.ChapterList
import io.kotest.matchers.shouldBe
import mihon.core.common.MangaOrdinal
import neiro.details.details
import neiro.downloads.KeptRow
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ChapterStats
import tachiyomi.domain.chapter.model.ContentAccess
import tachiyomi.domain.manga.model.ExternalLink
import tachiyomi.domain.manga.model.ExtraInfo
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaRating
import tachiyomi.domain.manga.model.MangaStats
import tachiyomi.domain.manga.model.MangaTracker
import java.util.Locale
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
        manga.copy(banner = "content://x").shownBanner shouldBe null
        // A file is only the user's to give
        manga.copy(source = 1, banner = "file:///x").shownBanner shouldBe null
        manga.copy(banner = "file:///x", given = manga.details).shownBanner shouldBe "file:///x"
        manga.copy(banner = "https://example.test/Landing Page_BG.jpg").shownBanner shouldBe
            "https://example.test/Landing Page_BG.jpg"
        manga.copy(language = "not a tag").shownLanguage shouldBe null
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
    fun `links leave out the trackers the series is on`() {
        val manga = Manga.create().copy(
            externalLinks = listOf(
                ExternalLink("Official", "https://example.test/x"),
                ExternalLink("anilist", "https://example.test/y"),
                ExternalLink("AL", "https://anilist.co/manga/30002"),
            ),
            trackers = mapOf(MangaTracker.AniList to "30002", MangaTracker.Kitsu to "7"),
        )
        val links = manga.shownLinks + manga.shownTrackers
        manga.untracked(links, emptySet()) shouldBe links
        manga.untracked(links, setOf(MangaTracker.AniList)).map { it.label } shouldBe listOf("Official", "Kitsu")
        // On a tracker the source doesn't name
        manga.untracked(links, setOf(MangaTracker.Bangumi)) shouldBe links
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
            isDated = true,
            note = "Premium",
            languageName = "Spanish",
            volume = null,
            number = null,
            views = 10,
            likes = null,
            hasMusic = true,
        )
        // Chapter.create() leaves the numbers "nan", which means unknown
        Chapter.create().volume shouldBe null
        chapterRow(Chapter.create().copy(number = MangaOrdinal("12"), volume = MangaOrdinal("2")), 0) { null }.let {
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
    fun `a chapter still to come has a date only when its source gave one`() {
        val fetched = Instant.fromEpochMilliseconds(500_000_040)
        fun dated(at: Long, access: ContentAccess) = chapterRow(
            Chapter.create().copy(
                dateFetch = fetched,
                dateUpload = Instant.fromEpochMilliseconds(at),
                contentAccess = access,
            ),
            now = 600_000_000,
        ) { null }.isDated
        val scheduled = ContentAccess.Scheduled(Instant.fromEpochMilliseconds(900_000_000))
        dated(500_000_000, scheduled) shouldBe false
        dated(400_000_000, scheduled) shouldBe true
        dated(900_000_000, scheduled) shouldBe true
        dated(500_000_000, ContentAccess.Open) shouldBe true
    }

    @Test
    fun `progress says nothing at the very start and end`() {
        progress(0.004f, Locale.US) shouldBe null
        progress(0.4f, Locale.US) shouldBe "40%"
        progress(0.996f, Locale.US) shouldBe null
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
    fun `a score is a percentage, and none when nobody gave one`() {
        percent(87, java.util.Locale.US) shouldBe "87%"
        percent(100, java.util.Locale.US) shouldBe "100%"
        fun shown(rating: MangaRating?) = Manga.create().copy(rating = rating).shownRating
        shown(MangaRating(100)) shouldBe MangaRating(100)
        listOf(null, MangaRating(0, 12), MangaRating(50, 0), MangaRating(101)).forEach { shown(it) shouldBe null }
    }

    @Test
    fun `a script or a region is no other language`() {
        isSameLanguage("zh-Hant", "ZH") shouldBe true
        isSameLanguage("ko", "en") shouldBe false
    }
}
