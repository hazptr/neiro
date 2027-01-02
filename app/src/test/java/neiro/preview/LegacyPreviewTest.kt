package neiro.preview

import eu.kanade.tachiyomi.data.backup.models.BackupChapter
import eu.kanade.tachiyomi.data.backup.models.BackupExternalLink
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import io.kotest.matchers.shouldBe
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.protobuf.ProtoBuf
import mihon.core.common.MangaOrdinal
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ChapterStats
import tachiyomi.domain.chapter.model.ChapterThumbnail
import tachiyomi.domain.chapter.model.ContentAccess
import tachiyomi.domain.manga.model.ContentRating
import tachiyomi.domain.manga.model.ExternalLink
import tachiyomi.domain.manga.model.ExtraInfo
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaRating
import tachiyomi.domain.manga.model.MangaStats
import tachiyomi.domain.manga.model.MangaTracker
import tachiyomi.domain.manga.model.PreferredReadingMode
import kotlin.time.Instant

class LegacyPreviewTest {

    /** A row as Neiro's store wrote it (`neiro_manga_meta.meta`). */
    private val mangaRow = """
        {"altTitles":["Toudaimori"],"banner":"https://example.test/b.jpg","language":"es-419",
        "originalLanguage":"ja","contentRating":"Mature","rating":{"score":87,"votes":120},
        "readingMode":"RightToLeft","trackers":{"AniList":"30002","Unknown":"1","Kitsu":" "},
        "links":[{"label":"Official","url":"https://example.test/x","language":"EN"}],
        "stats":{"views":5,"followers":0},"extraInfo":[{"label":"Year","value":"2001"}],"sexualContent":"Suggestive"}
    """.trimIndent()

    /** A row as Neiro's store wrote it (`neiro_chapter_meta.meta`), music under its old name. */
    private val chapterRow = """
        {"number":"12.5","volume":"2","scanlators":["Relay Scans","Night Owls"],"language":"es-419",
        "access":"Scheduled","unlockAt":2000,"note":"Premium",
        "thumbnail":{"url":"https://example.test/t.jpg","aspectRatio":0.7},"stats":{"likes":4},"backgroundMusic":true}
    """.trimIndent()

    private val mangaMeta = legacyJson.decodeFromString(LegacyMangaMeta.serializer(), mangaRow)
    private val chapterMeta = legacyJson.decodeFromString(LegacyChapterMeta.serializer(), chapterRow)

    @Test
    fun `the move fills Mihon's empty series fields`() {
        // As Mihon's migration leaves a series: the source's language, everything else empty
        val manga = Manga.create().copy(id = 1, title = "x", language = "en")
        fillFromLegacy(manga, mangaMeta, fallbackLanguage = "en") shouldBe manga.copy(
            altTitles = listOf("Toudaimori"),
            banner = "https://example.test/b.jpg",
            language = "es-419",
            originalLanguage = "ja",
            contentRating = ContentRating.Mature,
            rating = MangaRating(87, 120),
            preferredReadingMode = PreferredReadingMode.RightToLeft,
            externalLinks = listOf(ExternalLink("Official", "https://example.test/x", "en")),
            extraInfo = listOf(ExtraInfo("Year", "2001")),
            trackers = mapOf(MangaTracker.AniList to "30002"),
            stats = MangaStats(views = 5, followers = 0),
        )
    }

    @Test
    fun `Mihon's own series values win`() {
        val manga = Manga.create().copy(
            id = 1,
            title = "x",
            altTitles = listOf("Other"),
            banner = "https://example.test/mihon.jpg",
            language = "pt-br",
            originalLanguage = "ko",
            contentRating = ContentRating.Teen,
            rating = MangaRating(50),
            preferredReadingMode = PreferredReadingMode.LongStrip,
            externalLinks = listOf(ExternalLink("Site", "https://example.test/s")),
            extraInfo = listOf(ExtraInfo("Year", "1999")),
            trackers = mapOf(MangaTracker.Kitsu to "7"),
            stats = MangaStats(likes = 1),
        )
        fillFromLegacy(manga, mangaMeta, fallbackLanguage = "en") shouldBe manga
        // An empty row changes nothing either
        val empty = Manga.create().copy(id = 2, language = "en")
        fillFromLegacy(empty, LegacyMangaMeta(), fallbackLanguage = "en") shouldBe empty
    }

    @Test
    fun `the move fills Mihon's empty chapter fields`() {
        val chapter = Chapter.create().copy(id = 3, number = null, volume = null, language = "en")
        fillFromLegacy(chapter, chapterMeta, fallbackLanguage = "en", mangaLanguage = "es-419") shouldBe
            chapter.copy(
                number = MangaOrdinal.parse("12.5"),
                volume = MangaOrdinal.parse("2"),
                scanlators = listOf("Relay Scans", "Night Owls"),
                language = "es-419",
                contentAccess = ContentAccess.Scheduled(Instant.fromEpochMilliseconds(2000)),
                note = "Premium",
                thumbnail = ChapterThumbnail("https://example.test/t.jpg", 0.7),
                stats = ChapterStats(likes = 4),
                hasMusic = true,
            )
    }

    @Test
    fun `Mihon's own chapter values win, and the language follows the series'`() {
        val chapter = Chapter.create().copy(
            id = 3,
            number = MangaOrdinal.parse("12"),
            volume = MangaOrdinal.parse("1"),
            scanlators = listOf("Mihon Group"),
            language = "fr",
            contentAccess = ContentAccess.Locked,
            note = "Mihon",
            thumbnail = ChapterThumbnail("https://example.test/m.jpg"),
            stats = ChapterStats(views = 1),
        )
        fillFromLegacy(chapter, chapterMeta, fallbackLanguage = "en", mangaLanguage = "es-419") shouldBe
            chapter.copy(hasMusic = true)
        // A chapter without a row of its own takes the series' new language over the old fallback
        val plain = Chapter.create().copy(id = 4, language = "en")
        fillFromLegacy(plain, null, fallbackLanguage = "en", mangaLanguage = "es-419") shouldBe
            plain.copy(language = "es-419")
        fillFromLegacy(plain, null, fallbackLanguage = "en", mangaLanguage = "en") shouldBe plain
        // A scheduled chapter without its time reads as locked, as Mihon reads its column
        LegacyChapterMeta(access = "Scheduled").domainAccess shouldBe ContentAccess.Locked
        LegacyChapterMeta(number = "nan").domainNumber shouldBe null
    }

    @Test
    fun `what Mihon's migration made of the old columns counts as empty`() {
        val legacy = LegacyChapterMeta(number = "12.3456", scanlators = listOf("Relay Scans", "Night Owls"))
        // Migration 22: the float number rounded to 3 decimals, the joined groups as one
        val migrated = Chapter.create().copy(
            number = MangaOrdinal.parse("12.346"),
            scanlators = listOf("Relay Scans, Night Owls"),
        )
        fillFromLegacy(migrated, legacy, fallbackLanguage = null, mangaLanguage = null) shouldBe migrated.copy(
            number = MangaOrdinal.parse("12.3456"),
            scanlators = listOf("Relay Scans", "Night Owls"),
        )
        // A letter is lost there
        LegacyChapterMeta(number = "7.0").numberOver(MangaOrdinal("7")).toString() shouldBe "7"
        LegacyChapterMeta(number = "7a").numberOver(MangaOrdinal("7")).toString() shouldBe "7a"
        // Anything else is Mihon's own
        legacy.numberOver(MangaOrdinal("13")).toString() shouldBe "13"
        legacy.scanlatorsOver(listOf("Night Owls")) shouldBe listOf("Night Owls")
        LegacyChapterMeta(number = "nan").numberOver(MangaOrdinal("12")).toString() shouldBe "12"
        LegacyChapterMeta().scanlatorsOver(emptyList()) shouldBe emptyList()
        // Restoring an older backup alike
        val backup = BackupChapter(
            url = "/c",
            name = "c",
            number = "12.346",
            scanlators = listOf("Relay Scans, Night Owls"),
        )
        val backupManga = BackupManga(
            source = 1,
            url = "/m",
            chapters = listOf(backup),
            neiroPreview = """{"chapters":{"/c":{"number":"12.3456","scanlators":["Relay Scans","Night Owls"]}}}""",
        )
        LegacyPreviewBackup.fill(backupManga)
        backup.number shouldBe "12.3456"
        backup.scanlators shouldBe listOf("Relay Scans", "Night Owls")
    }

    @OptIn(ExperimentalSerializationApi::class)
    @Test
    fun `old backups restore field 9100 into Mihon's fields`() {
        val backup = BackupManga(
            source = 1,
            url = "/m",
            title = "x",
            chapters = listOf(
                BackupChapter(url = "/c/1", name = "One"),
                BackupChapter(url = "/c/2", name = "Two", scanlators = listOf("Mihon Group"), hasMusic = false),
            ),
            neiroPreview = """{"manga":$mangaRow,"chapters":{"/c/1":$chapterRow,""" +
                """"/c/2":{"scanlators":["Old"],"backgroundMusic":true}}}""",
        )
        // Through the proto encoding, as a backup file holds it
        val restored = ProtoBuf.decodeFromByteArray(
            BackupManga.serializer(),
            ProtoBuf.encodeToByteArray(BackupManga.serializer(), backup),
        )
        LegacyPreviewBackup.fill(listOf(restored))

        val manga = restored.getMangaImpl()
        manga.altTitles shouldBe listOf("Toudaimori")
        manga.banner shouldBe "https://example.test/b.jpg"
        manga.language shouldBe "es-419"
        manga.originalLanguage shouldBe "ja"
        manga.contentRating shouldBe ContentRating.Mature
        manga.rating shouldBe MangaRating(87, 120)
        manga.preferredReadingMode shouldBe PreferredReadingMode.RightToLeft
        manga.externalLinks shouldBe listOf(ExternalLink("Official", "https://example.test/x", "en"))
        manga.extraInfo shouldBe listOf(ExtraInfo("Year", "2001"))
        manga.trackers shouldBe mapOf(MangaTracker.AniList to "30002")
        manga.stats shouldBe MangaStats(views = 5, followers = 0)

        val first = restored.chapters[0].toChapterImpl()
        first.number shouldBe MangaOrdinal.parse("12.5")
        first.volume shouldBe MangaOrdinal.parse("2")
        first.scanlators shouldBe listOf("Relay Scans", "Night Owls")
        first.language shouldBe "es-419"
        first.contentAccess shouldBe ContentAccess.Scheduled(Instant.fromEpochMilliseconds(2000))
        first.note shouldBe "Premium"
        first.thumbnail shouldBe ChapterThumbnail("https://example.test/t.jpg", 0.7)
        first.stats shouldBe ChapterStats(likes = 4)
        first.hasMusic shouldBe true
        // The backup's own values win
        val second = restored.chapters[1].toChapterImpl()
        second.scanlators shouldBe listOf("Mihon Group")
        second.hasMusic shouldBe true
    }

    @Test
    fun `backups with Mihon's fields keep them, and unreadable 9100 is skipped`() {
        val backup = BackupManga(
            source = 1,
            url = "/m",
            banner = "https://example.test/mihon.jpg",
            language = "pt-br",
            externalLinks = listOf(BackupExternalLink("Site", "https://example.test/s")),
            neiroPreview = """{"manga":$mangaRow}""",
        )
        LegacyPreviewBackup.fill(backup)
        backup.banner shouldBe "https://example.test/mihon.jpg"
        backup.language shouldBe "pt-br"
        backup.externalLinks.map { it.url } shouldBe listOf("https://example.test/s")
        backup.altTitles shouldBe listOf("Toudaimori")

        val broken = BackupManga(source = 1, url = "/b", neiroPreview = "{not json")
        LegacyPreviewBackup.fill(broken)
        broken.altTitles shouldBe emptyList()
        val none = BackupManga(source = 1, url = "/n")
        LegacyPreviewBackup.fill(none)
        none.banner shouldBe null
    }
}
