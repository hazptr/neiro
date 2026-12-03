package neiro.preview

import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import eu.kanade.tachiyomi.source.model.ThumbnailInfo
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
            sexualContent = SManga.SexualContent.Suggestive
            rating = SManga.Rating(87, 120)
            banner = "https://example.test/banner.webp"
            externalLinks = listOf(
                SManga.ExternalLink("Official", "https://example.test/x"),
                SManga.ExternalLink("Bad", "ftp://x"),
            )
            trackers = mapOf(SManga.Tracker.AniList to "30002", SManga.Tracker.Kitsu to " ")
        }
        val meta = MangaMeta.of(manga)
        meta.altTitles shouldBe listOf("Toudaimori")
        meta.originalLanguage shouldBe "ja"
        meta.isEmpty shouldBe false
        meta.shownSexualContent shouldBe "Suggestive"
        meta.rating shouldBe MangaMeta.Rating(87, 120)
        meta.banner shouldBe "https://example.test/banner.webp"
        meta.links shouldBe listOf(MangaMeta.Link("Official", "https://example.test/x"))
        meta.trackers shouldBe mapOf("AniList" to "30002")
        meta.shownTrackers shouldBe listOf(MangaMeta.Link("AniList", "https://anilist.co/manga/30002"))
    }

    @Test
    @Suppress("DEPRECATION")
    fun `the 1_7_0-pr1 score counts as the rating when the source sets no rating`() {
        val manga = SManga.create().apply {
            title = "x"
            score = 87
        }
        MangaMeta.of(manga).rating shouldBe MangaMeta.Rating(87, null)
        manga.rating = SManga.Rating(92, 5)
        MangaMeta.of(manga).rating shouldBe MangaMeta.Rating(92, 5)
    }

    @Test
    fun `out-of-range ratings and negative votes are dropped`() {
        val manga = SManga.create().apply {
            title = "x"
            rating = SManga.Rating(110)
        }
        MangaMeta.of(manga).rating shouldBe null
        manga.rating = SManga.Rating(50, -3)
        MangaMeta.of(manga).rating shouldBe MangaMeta.Rating(50, null)
    }

    @Test
    fun `rating shows as stars to the nearest half and a value out of ten`() {
        ratingValue(92, java.util.Locale.US) shouldBe "9.2"
        ratingValue(90, java.util.Locale.US) shouldBe "9.0"
        ratingValue(87, java.util.Locale.GERMANY) shouldBe "8,7"
        ratingHalfStars(92) shouldBe 9
        ratingHalfStars(87) shouldBe 9
        ratingHalfStars(84) shouldBe 8
        ratingHalfStars(0) shouldBe 0
        ratingHalfStars(100) shouldBe 10
    }

    @Test
    fun `stored rows round-trip`() {
        val json = kotlinx.serialization.json.Json {
            ignoreUnknownKeys = true
            explicitNulls = false
        }
        val manga = SManga.create().apply {
            title = "x"
            banner = "https://example.test/b.jpg"
            rating = SManga.Rating(92)
            trackers = mapOf(SManga.Tracker.MyAnimeList to "2")
        }
        val meta = MangaMeta.of(manga)
        val encoded = json.encodeToString(MangaMeta.serializer(), meta)
        json.decodeFromString(MangaMeta.serializer(), encoded) shouldBe meta
        val chapter = ChapterMeta.of(
            SChapter.create().apply {
                name = "x"
                thumbnail = SChapter.Thumbnail("https://example.test/t.jpg", 0.7)
            },
        )
        json.decodeFromString(ChapterMeta.serializer(), json.encodeToString(ChapterMeta.serializer(), chapter)) shouldBe
            chapter
    }

    @Test
    @Suppress("UNCHECKED_CAST")
    fun `extensions built against the keiyoushi preview stub show their data`() {
        val manga = SManga.create().apply {
            title = "x"
            rating = SManga.Rating(4.5, 5, 30)
            links = listOf(SManga.Link("Store", "https://example.test/s", "ja"))
            externalLinks = listOf(
                SManga.ExternalLink("Official", "https://example.test/o"),
                SManga.ExternalLink("Store again", "https://example.test/s"),
            )
            // The stub's Map<String, String>: same JVM type, string keys at run time
            trackers = mapOf("anilist" to "30002", "Kitsu" to "7", "Site wiki" to "https://wiki.test/x", "Other" to "9")
                as Map<SManga.Tracker, String>
        }
        manga.rating!!.score shouldBe 90
        manga.rating!!.value shouldBe 4.5
        manga.rating!!.max shouldBe 5
        SManga.Rating(87).value shouldBe 87.0
        SManga.Rating(87).max shouldBe 100
        SManga.Rating(11.0, 10).score shouldBe -1
        SManga.Rating(1.0, 0).score shouldBe -1
        val meta = MangaMeta.of(manga)
        meta.rating shouldBe MangaMeta.Rating(90, 30)
        meta.links shouldBe listOf(
            MangaMeta.Link("Official", "https://example.test/o"),
            MangaMeta.Link("Store again", "https://example.test/s"),
        )
        meta.shownTrackers shouldBe listOf(
            MangaMeta.Link("AniList", "https://anilist.co/manga/30002"),
            MangaMeta.Link("Kitsu", "https://kitsu.app/manga/7"),
            MangaMeta.Link("Site wiki", "https://wiki.test/x"),
            MangaMeta.Link("Other: 9", ""),
        )
        val chapter = SChapter.create().apply { name = "x" }
        chapter.setThumbnailInfo(ThumbnailInfo("https://example.test/t.jpg", 1.5))
        chapter.thumbnail!!.url shouldBe "https://example.test/t.jpg"
        chapter.getThumbnailInfo()!!.aspectRatio shouldBe 1.5
        chapter.setThumbnailInfo(ThumbnailInfo(null))
        chapter.thumbnail shouldBe null
        // Both getters exist on the interface with their own return types
        SChapter::class.java.methods.filter {
            it.name == "getThumbnail"
        }.map { it.returnType.simpleName }.toSet() shouldBe
            setOf("Thumbnail", "ThumbnailInfo")
    }

    @Test
    fun `tracker pages`() {
        val urls = SManga.Tracker.entries.associateWith { trackerUrl(it, "42") }
        urls shouldBe mapOf(
            SManga.Tracker.AniList to "https://anilist.co/manga/42",
            SManga.Tracker.Bangumi to "https://bgm.tv/subject/42",
            SManga.Tracker.Comick to "https://comick.io/comic/42",
            SManga.Tracker.Hikka to "https://hikka.io/manga/42",
            SManga.Tracker.Kitsu to "https://kitsu.app/manga/42",
            SManga.Tracker.MangaBaka to "https://mangabaka.org/42",
            SManga.Tracker.MangaUpdates to "https://www.mangaupdates.com/series.html?id=42",
            SManga.Tracker.MyAnimeList to "https://myanimelist.net/manga/42",
            SManga.Tracker.Shikimori to "https://shikimori.io/mangas/42",
            SManga.Tracker.AnimePlanet to "https://www.anime-planet.com/manga/42",
            SManga.Tracker.NovelUpdates to "https://www.novelupdates.com/series/42",
        )
        trackerUrl(SManga.Tracker.MangaUpdates, "pb8uwds") shouldBe "https://www.mangaupdates.com/series/pb8uwds"
        trackerUrl(SManga.Tracker.Hikka, "some-title-1a2b") shouldBe "https://hikka.io/manga/some-title-1a2b"
        trackerUrl(SManga.Tracker.AniList, "1/../x") shouldBe null
        trackerUrl(SManga.Tracker.AniList, "1?a") shouldBe null
        trackerUrl(SManga.Tracker.AniList, " ") shouldBe null
        SManga.Tracker.entries.map { it.title } shouldBe listOf(
            "AniList", "Bangumi", "Comick", "Hikka", "Kitsu", "MangaBaka", "MangaUpdates", "MyAnimeList",
            "Shikimori", "Anime-Planet", "NovelUpdates",
        )
    }

    @Test
    fun `chapter thumbnails keep a web url and clamp their aspect ratio`() {
        fun meta(url: String, aspect: Double) = ChapterMeta.of(
            SChapter.create().apply {
                name = "x"
                thumbnail = SChapter.Thumbnail(url, aspect)
            },
        )
        meta("https://example.test/t.jpg", 0.7).thumbnail shouldBe
            ChapterMeta.Thumbnail("https://example.test/t.jpg", 0.7)
        meta("content://x", 1.0).thumbnail shouldBe null
        meta("content://x", 1.0).isEmpty shouldBe true
        thumbnailAspect(0.7) shouldBe 0.7f
        thumbnailAspect(0.1) shouldBe 0.5f
        thumbnailAspect(5.0) shouldBe 2f
        thumbnailAspect(Double.NaN) shouldBe 1f
        thumbnailAspect(0.0) shouldBe 1f
        thumbnailAspect(-2.0) shouldBe 1f
        SChapter.Thumbnail("https://example.test/t.jpg").aspectRatio shouldBe 1.0
    }

    @Test
    fun `an update evaluates each callback once`() {
        var calls = 0
        val manga = SManga.create().apply { title = "x" }
        val update = SMangaUpdate(
            manga = {
                calls++
                manga
            },
            chapters = { emptyList() },
        )
        kotlinx.coroutines.runBlocking {
            update.manga() shouldBe manga
            update.manga() shouldBe manga
        }
        calls shouldBe 1
        // The getters extensions built against tachiyomix 1.6 call
        val legacy = SMangaUpdate::class.java.methods.filter { it.name == "getManga" || it.name == "getChapters" }
            .associate { "${it.name}:${it.returnType.simpleName}" to it.invoke(update) }
        legacy.keys shouldBe setOf("getManga:SManga", "getManga:Function1", "getChapters:List", "getChapters:Function1")
        legacy["getManga:SManga"] shouldBe manga
        legacy["getChapters:List"] shouldBe emptyList<SChapter>()
        calls shouldBe 1
    }

    @Test
    fun `chapter facts and mixed languages`() {
        val chapter = SChapter.create().apply {
            name = "Ch.31"
            url = "/c/31"
            scanlators = listOf("Relay Scans", " ", "Relay Scans")
            language = "es-419"
            contentAccess = SChapter.ContentAccess.Locked
            note = " Premium "
        }
        val meta = ChapterMeta.of(chapter)
        meta shouldBe
            ChapterMeta(scanlators = listOf("Relay Scans"), language = "es-419", access = "Locked", note = "Premium")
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

    @Test
    fun `scheduled chapters are locked until they unlock`() {
        val chapter = SChapter.create().apply {
            name = "x"
            contentAccess = SChapter.ContentAccess.Scheduled(kotlin.time.Instant.fromEpochMilliseconds(2_000))
        }
        val meta = ChapterMeta.of(chapter)
        meta.isLocked(1_000) shouldBe true
        meta.unlocksAt(1_000) shouldBe 2_000L
        meta.isLocked(3_000) shouldBe false
        meta.unlocksAt(3_000) shouldBe null
        ChapterMeta.of(
            SChapter.create().apply {
                name = "y"
                contentAccess = SChapter.ContentAccess.Unlocked
            },
        ).isLocked(0) shouldBe
            false
    }
}
