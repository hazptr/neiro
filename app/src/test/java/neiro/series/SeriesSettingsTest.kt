package neiro.series

import android.database.SQLException
import eu.kanade.tachiyomi.data.backup.create.creators.PreferenceBackupCreator
import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupPreference
import eu.kanade.tachiyomi.data.backup.models.StringPreferenceValue
import eu.kanade.tachiyomi.data.backup.restore.restorers.PreferenceRestorer
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.comparables.shouldBeGreaterThanOrEqualTo
import io.kotest.matchers.comparables.shouldBeLessThan
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.protobuf.ProtoBuf
import neiro.data.db.NeiroTables
import neiro.db.TestDatabase
import neiro.downloads.DownloadIndex
import neiro.library.SeriesKey
import neiro.migrators.MigratorStore
import neiro.readinglog.ReadingLog
import neiro.series.SeriesSettings.Companion.CHAPTERS_LOCKED
import neiro.series.SeriesSettings.Companion.CHAPTER_LANGUAGES_HIDDEN
import neiro.series.SeriesSettings.Companion.CHAPTER_LANGUAGE_DISPLAY
import neiro.series.SeriesSettings.Companion.CHAPTER_THUMBNAILS
import neiro.series.SeriesSettings.Companion.TRACKING_ASKED
import neiro.series.SeriesSettings.Companion.UPLOADS_GROUP_ORDER
import neiro.series.SeriesSettings.Companion.UPLOADS_MODE
import neiro.series.SeriesSettings.Companion.UPLOADS_SEEDED
import neiro.series.SeriesSettings.Slot
import neiro.uploads.ChapterUploads
import neiro.uploads.ChapterUploadsPreferences
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.domain.manga.model.Manga
import kotlin.reflect.full.callSuspendBy
import kotlin.reflect.full.declaredFunctions
import kotlin.reflect.jvm.isAccessible
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

class SeriesSettingsTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val opened = mutableListOf<TestDatabase>()

    private fun open() = TestDatabase().also { opened += it }

    private fun TestDatabase.settings(
        preferences: FakeSharedPreferences = FakeSharedPreferences(),
        restoring: Boolean = false,
        flushTimeout: Duration = SeriesSettings.FLUSH_TIMEOUT,
    ) = SeriesSettings(db, preferences, scope, { restoring }, flushTimeout)

    @AfterEach
    fun tearDown() {
        scope.cancel()
        opened.forEach { it.close() }
    }

    private val a = SeriesKey(1, "/m/1")
    private val b = SeriesKey(1, "/m/2")

    private suspend fun TestDatabase.table() =
        rows("SELECT source_id, url, name, value FROM neiro_series_setting ORDER BY source_id, url, name", 4)

    private fun manga(key: SeriesKey) = Manga.create().copy(source = key.source, url = key.url)

    @Test
    fun `settings read at once, reach the table and load again`() = runBlocking<Unit> {
        val t = open()
        t.manga(1)
        t.manga(2)
        val settings = t.settings()
        settings.get(a, UPLOADS_MODE) shouldBe null

        settings.set(a, UPLOADS_MODE, "ONE_PER_CHAPTER")
        settings.set(a, UPLOADS_GROUP_ORDER, "[\"x\"]")
        settings.set(b, UPLOADS_MODE, "ALL_UPLOADS")
        settings.get(a, UPLOADS_MODE) shouldBe "ONE_PER_CHAPTER"
        settings.set(b, UPLOADS_MODE, null)
        settings.get(b, UPLOADS_MODE) shouldBe null
        settings.flush()

        t.table() shouldBe listOf(
            listOf("1", "/m/1", UPLOADS_GROUP_ORDER, "[\"x\"]"),
            listOf("1", "/m/1", UPLOADS_MODE, "ONE_PER_CHAPTER"),
        )
        t.settings().all() shouldBe mapOf(
            Slot(a, UPLOADS_MODE) to "ONE_PER_CHAPTER",
            Slot(a, UPLOADS_GROUP_ORDER) to "[\"x\"]",
        )
    }

    @Test
    fun `a setting for a series not in the database isn't kept`() = runBlocking<Unit> {
        val t = open()
        val settings = t.settings()
        settings.set(a, UPLOADS_MODE, "ONE_PER_CHAPTER")
        settings.flush()
        settings.get(a, UPLOADS_MODE) shouldBe null
        t.table() shouldBe emptyList()
    }

    @Test
    fun `settings go with their series and a series coming back starts without them`() = runBlocking<Unit> {
        val t = open()
        // a is the highest id, so its id goes to the next series
        t.manga(2, url = a.url)
        t.manga(1, url = b.url, favorite = true)
        val settings = t.settings()
        settings.set(a, UPLOADS_MODE, "ONE_PER_CHAPTER")
        settings.set(b, UPLOADS_MODE, "ONE_PER_CHAPTER")
        settings.flush()

        // Clear database, through Mihon's own query (it notifies Mihon's listeners)
        t.database.mangaQueries.deleteNonLibraryManga(listOf(1L), 0L)
        settings.flush()

        t.table() shouldBe listOf(listOf("1", "/m/2", UPLOADS_MODE, "ONE_PER_CHAPTER"))
        settings.get(a, UPLOADS_MODE) shouldBe null
        // The same series again, under the reused highest id or another one
        t.manga(null, url = "/m/1")
        t.column("SELECT id FROM manga WHERE remote_url = '/m/1'") shouldBe listOf("2")
        settings.get(a, UPLOADS_MODE) shouldBe null
        t.settings().get(a, UPLOADS_MODE) shouldBe null
        settings.get(b, UPLOADS_MODE) shouldBe "ONE_PER_CHAPTER"
    }

    @Test
    fun `settings follow a source migrator's move, swapped urls and a stale row at the target included`() =
        runBlocking<Unit> {
            val t = open()
            t.manga(1)
            t.manga(2)
            val settings = t.settings()
            settings.set(a, UPLOADS_MODE, "ONE_PER_CHAPTER")
            settings.set(b, UPLOADS_GROUP_ORDER, "[\"y\"]")
            settings.flush()
            // A row left at the target key, as a restore can leave before its series comes
            t.exec("INSERT INTO neiro_series_setting VALUES (2, '/n/1', 'uploads_mode', 'ALL_UPLOADS')")

            MigratorStore(t.db, ReadingLog(t.db), DownloadIndex(t.db)).move(2, mapOf(1L to "/n/1", 2L to "/n/2"))
            settings.flush()

            t.table() shouldBe listOf(
                listOf("2", "/n/1", UPLOADS_MODE, "ONE_PER_CHAPTER"),
                listOf("2", "/n/2", UPLOADS_GROUP_ORDER, "[\"y\"]"),
            )
            settings.get(SeriesKey(2, "/n/1"), UPLOADS_MODE) shouldBe "ONE_PER_CHAPTER"
            settings.get(SeriesKey(2, "/n/2"), UPLOADS_GROUP_ORDER) shouldBe "[\"y\"]"
            settings.get(a, UPLOADS_MODE) shouldBe null

            // Swapping two series' urls in place
            MigratorStore(t.db, ReadingLog(t.db), DownloadIndex(t.db)).move(2, mapOf(1L to "/n/2", 2L to "/n/1"))
            settings.flush()
            settings.get(SeriesKey(2, "/n/2"), UPLOADS_MODE) shouldBe "ONE_PER_CHAPTER"
            settings.get(SeriesKey(2, "/n/1"), UPLOADS_GROUP_ORDER) shouldBe "[\"y\"]"
            settings.all().size shouldBe 2
        }

    @Test
    fun `older builds' preferences are imported once and removed`() = runBlocking<Unit> {
        val t = open()
        t.manga(1)
        t.manga(2)
        t.manga(3, url = "/m/with_underscore", source = 7)
        val preferences = FakeSharedPreferences(
            mapOf(
                "neiro_uploads_mode_1_/m/1" to "ONE_PER_CHAPTER",
                "neiro_uploads_group_order_1_/m/1" to "[\"Alpha\",\"Beta\"]",
                "neiro_uploads_seeded_1_/m/1" to setOf("Delta", "Beta"),
                "neiro_uploads_order_1_/m/2" to "Gamma\n\nAlpha, Beta\n",
                "neiro_uploads_mode_7_/m/with_underscore" to "ALL_UPLOADS",
                "neiro_chapter_thumbnails_1_/m/2" to "hidden",
                // Empty values and unreadable keys go without a row
                "neiro_uploads_mode_1_/m/9" to "",
                "neiro_uploads_seeded_x_/m/1" to setOf("Delta"),
                "neiro_uploads_group_order_1_/m/9" to "not json",
                "neiro_chapter_thumbnails_1_/m/1" to false,
                // Not series settings
                "pref_neiro_uploads_mode" to "ONE_PER_CHAPTER",
                "pref_neiro_uploads_blocked_groups" to "Delta, Epsilon",
                "pref_neiro_chapter_thumbnails" to false,
            ),
        )
        val settings = t.settings(preferences)

        settings.all() shouldBe mapOf(
            Slot(a, UPLOADS_MODE) to "ONE_PER_CHAPTER",
            Slot(a, UPLOADS_GROUP_ORDER) to "[\"Alpha\",\"Beta\"]",
            Slot(a, UPLOADS_SEEDED) to "[\"Beta\",\"Delta\"]",
            // The older order wins over the newer key, as a restore of an older backup brings it
            Slot(b, UPLOADS_GROUP_ORDER) to "[\"Gamma\",\"Alpha, Beta\"]",
            Slot(SeriesKey(7, "/m/with_underscore"), UPLOADS_MODE) to "ALL_UPLOADS",
            Slot(b, CHAPTER_THUMBNAILS) to "hidden",
        )
        t.table().size shouldBe 6
        preferences.all shouldBe mapOf(
            "pref_neiro_uploads_mode" to "ONE_PER_CHAPTER",
            "pref_neiro_uploads_blocked" to setOf("Delta", "Epsilon"),
            "pref_neiro_chapter_thumbnails" to false,
        )
        // Nothing left: a second start imports nothing and keeps the rows
        t.settings(preferences).all().size shouldBe 6
    }

    @Test
    fun `imported settings of series not in the database are dropped at the next start, not during a restore`() =
        runBlocking<Unit> {
            val t = open()
            t.manga(1)
            val preferences = FakeSharedPreferences(
                mapOf(
                    "neiro_uploads_mode_1_/m/1" to "ONE_PER_CHAPTER",
                    "neiro_uploads_mode_1_/m/2" to "ONE_PER_CHAPTER",
                ),
            )
            t.settings(preferences, restoring = true).all().keys shouldBe
                setOf(Slot(a, UPLOADS_MODE), Slot(b, UPLOADS_MODE))
            t.settings(preferences, restoring = true).all().size shouldBe 2
            // The restore is over and series 2 never came
            t.settings(preferences).all().keys shouldBe setOf(Slot(a, UPLOADS_MODE))
            t.table().size shouldBe 1
        }

    @Test
    fun `a restore's preferences are imported while the app runs, the restored values winning`() = runBlocking<Unit> {
        val t = open()
        t.manga(1)
        t.manga(2)
        val preferences = FakeSharedPreferences()
        val settings = t.settings(preferences, restoring = true)
        settings.set(a, UPLOADS_MODE, "ALL_UPLOADS")
        settings.set(a, UPLOADS_SEEDED, "[\"Delta\"]")
        settings.set(b, UPLOADS_MODE, "ALL_UPLOADS")
        settings.set(b, TRACKING_ASKED, "[\"1\"]")
        settings.flush()

        // As Mihon's PreferenceRestorer writes a string preference: when absent or a string
        val store = AndroidPreferenceStore(preferences)
        val backup = SeriesSettingsBackup.encode(
            mapOf(
                Slot(a, UPLOADS_MODE) to "ONE_PER_CHAPTER",
                Slot(a, UPLOADS_SEEDED) to "[\"Epsilon\"]",
                Slot(b, TRACKING_ASKED) to "[\"2\"]",
                // Its series comes later in the same restore
                Slot(SeriesKey(1, "/m/3"), UPLOADS_MODE) to "ONE_PER_CHAPTER",
            ),
        )
        store.getString(SeriesSettingsBackup.KEY).set(backup)
        store.getString("neiro_uploads_group_order_1_/m/2").set("[\"Old\"]")
        preferences.awaitListeners()
        settings.flush()

        val restored = mapOf(
            Slot(a, UPLOADS_MODE) to "ONE_PER_CHAPTER",
            Slot(a, UPLOADS_SEEDED) to "[\"Delta\",\"Epsilon\"]",
            Slot(b, UPLOADS_MODE) to "ALL_UPLOADS",
            Slot(b, UPLOADS_GROUP_ORDER) to "[\"Old\"]",
            Slot(b, TRACKING_ASKED) to "[\"1\",\"2\"]",
            Slot(SeriesKey(1, "/m/3"), UPLOADS_MODE) to "ONE_PER_CHAPTER",
        )
        settings.all() shouldBe restored
        preferences.all.shouldBeEmpty()
        // Series 3 arrives once the settings are in, and keeps them past the next start's sweep
        t.manga(3)
        t.settings(preferences).all() shouldBe restored
        t.table().size shouldBe 6
    }

    @Test
    fun `an unreadable backup value is removed without rows`() = runBlocking<Unit> {
        val t = open()
        t.manga(1)
        val preferences = FakeSharedPreferences(mapOf(SeriesSettingsBackup.KEY to "{not json"))
        t.settings(preferences).all().shouldBeEmpty()
        preferences.all.shouldBeEmpty()
    }

    @Test
    fun `a backup's values that its setting can't read are dropped, the others imported`() = runBlocking<Unit> {
        val t = open()
        t.manga(1)
        t.manga(2)
        val value = """{"format":1,"series":[
            {"source":1,"url":"/m/1","settings":{"chapter_thumbnails":"junk","uploads_mode":"ALL_UPLOADS",
                "uploads_group_order":"[\"A\"]","uploads_seeded":"[\"D\"]","later_setting":"x",
                "chapter_language_display":"code","chapter_languages_hidden":"[\"es\"]"}},
            {"source":1,"url":"/m/2","settings":{"chapter_thumbnails":"","uploads_mode":"",
                "uploads_group_order":"not json","uploads_seeded":"[]",
                "chapter_language_display":"junk","chapter_languages_hidden":"not json"}}
        ]}"""
        val preferences = FakeSharedPreferences(mapOf(SeriesSettingsBackup.KEY to value))
        t.settings(preferences).all() shouldBe mapOf(
            Slot(a, UPLOADS_MODE) to "ALL_UPLOADS",
            Slot(a, UPLOADS_GROUP_ORDER) to "[\"A\"]",
            Slot(a, UPLOADS_SEEDED) to "[\"D\"]",
            Slot(a, CHAPTER_LANGUAGE_DISPLAY) to "code",
            Slot(a, CHAPTER_LANGUAGES_HIDDEN) to "[\"es\"]",
            // A setting of a later build is kept for it
            Slot(a, "later_setting") to "x",
        )
        t.table().size shouldBe 6
        preferences.all.shouldBeEmpty()
    }

    @Test
    fun `a backup carries the table as one preference, replacing a stale copy`() {
        val others = listOf(BackupPreference("pref_other", StringPreferenceValue("x")))
        SeriesSettingsBackup.withSettings(others, emptyMap()) shouldBe others
        SeriesSettingsBackup.withSettings(
            others + BackupPreference("neiro_uploads_seeded_1_/m/1", StringPreferenceValue("x")) +
                BackupPreference("neiro_chapter_thumbnails_1_/m/1", StringPreferenceValue("hidden")),
            emptyMap(),
        ) shouldBe others
        // A stale copy and an older build's key not imported yet
        val stale = others + BackupPreference(SeriesSettingsBackup.KEY, StringPreferenceValue("old")) +
            BackupPreference("neiro_uploads_mode_1_/m/1", StringPreferenceValue("ALL_UPLOADS")) +
            BackupPreference("neiro_chapter_thumbnails_1_/m/2", StringPreferenceValue("shown"))
        val settings = mapOf(
            Slot(b, UPLOADS_MODE) to "ALL_UPLOADS",
            Slot(b, CHAPTER_THUMBNAILS) to "hidden",
            Slot(a, UPLOADS_SEEDED) to "[\"D\"]",
        )
        val backed = SeriesSettingsBackup.withSettings(stale, settings)
        backed.map { it.key } shouldBe listOf("pref_other", SeriesSettingsBackup.KEY)
        val value = (backed.last().value as StringPreferenceValue).value
        value shouldBe """{"format":1,"series":[{"source":1,"url":"/m/1","settings":{"uploads_seeded":"[\"D\"]"}},""" +
            """{"source":1,"url":"/m/2","settings":{"chapter_thumbnails":"hidden","uploads_mode":"ALL_UPLOADS"}}]}"""
        SeriesSettingsBackup.decode(value)!!.toSet() shouldBe setOf(
            SeriesSettingsImport.Row(b, UPLOADS_MODE, "ALL_UPLOADS"),
            SeriesSettingsImport.Row(b, CHAPTER_THUMBNAILS, "hidden"),
            SeriesSettingsImport.Row(a, UPLOADS_SEEDED, "[\"D\"]"),
        )
    }

    @Test
    fun `settings survive a backup restored into Mihon, backed up there and restored into Neiro`() = runBlocking<Unit> {
        val neiro = open()
        neiro.manga(1)
        neiro.manga(2)
        val neiroPreferences = FakeSharedPreferences(
            mapOf(
                "pref_neiro_uploads_mode" to "ONE_PER_CHAPTER",
                "pref_neiro_chapter_thumbnails" to false,
                // An older build's choice: imported, then in the backup only as part of the table
                "neiro_chapter_thumbnails_1_/m/2" to "shown",
            ),
        )
        val settings = neiro.settings(neiroPreferences)
        settings.set(a, UPLOADS_MODE, "ONE_PER_CHAPTER")
        settings.set(a, CHAPTER_THUMBNAILS, "hidden")
        settings.set(a, UPLOADS_GROUP_ORDER, "[\"B\",\"A\"]")
        settings.set(b, UPLOADS_SEEDED, "[\"C\"]")
        settings.set(a, CHAPTER_LANGUAGE_DISPLAY, "code")
        settings.set(b, CHAPTER_LANGUAGES_HIDDEN, "[\"es\",\"ja\"]")
        settings.set(a, CHAPTERS_LOCKED, "without")
        settings.flush()
        val expected = settings.all()

        // Neiro's backup: Mihon's app preferences plus the hook's line
        val neiroBackup = SeriesSettingsBackup.withSettings(appPreferences(neiroPreferences), settings.allForBackup())
        // Restored into Mihon, which keeps the value as an ordinary preference, and backed up there
        val mihonPreferences = FakeSharedPreferences()
        restore(protoRoundTrip(neiroBackup), mihonPreferences)
        val mihonBackup = appPreferences(mihonPreferences)
        mihonBackup.map { it.key }.toSet() shouldBe
            setOf("pref_neiro_uploads_mode", "pref_neiro_chapter_thumbnails", SeriesSettingsBackup.KEY)

        // Restored into a fresh Neiro whose restore also brings the series
        val fresh = open()
        val freshPreferences = FakeSharedPreferences()
        val restored = fresh.settings(freshPreferences, restoring = true)
        restored.all().shouldBeEmpty()
        restore(protoRoundTrip(mihonBackup), freshPreferences)
        fresh.manga(1)
        fresh.manga(2)
        freshPreferences.awaitListeners()
        restored.flush()

        expected[Slot(b, CHAPTER_THUMBNAILS)] shouldBe "shown"
        expected[Slot(b, CHAPTER_LANGUAGES_HIDDEN)] shouldBe "[\"es\",\"ja\"]"
        restored.all()[Slot(a, CHAPTERS_LOCKED)] shouldBe "without"
        restored.all() shouldBe expected
        freshPreferences.all shouldBe
            mapOf("pref_neiro_uploads_mode" to "ONE_PER_CHAPTER", "pref_neiro_chapter_thumbnails" to false)
        fresh.settings(freshPreferences).all() shouldBe expected
    }

    @Test
    fun `chapter upload preferences read and write the series settings`() = runBlocking<Unit> {
        val t = open()
        t.manga(1)
        val preferences = FakeSharedPreferences()
        val settings = t.settings(preferences)
        val uploads = ChapterUploadsPreferences(AndroidPreferenceStore(preferences), settings)
        val manga = manga(a)
        uploads.effectiveMode(manga) shouldBe ChapterUploads.Mode.ONE_PER_CHAPTER

        uploads.titleMode(manga).set(ChapterUploads.Mode.ALL_UPLOADS.name)
        uploads.titleOrder(manga).set(listOf("B", "A"))
        uploads.seeded(manga).set(setOf("D", "C"))
        uploads.effectiveMode(manga) shouldBe ChapterUploads.Mode.ALL_UPLOADS
        uploads.effectiveOrder(manga) shouldBe listOf("B", "A")
        uploads.seeded(manga).get() shouldBe setOf("C", "D")
        // The seeder's write is in the table when it returns
        uploads.setSeeded(manga, setOf("E", "C", "D"))
        t.table().last() shouldBe listOf("1", "/m/1", UPLOADS_SEEDED, "[\"C\",\"D\",\"E\"]")
        settings.flush()
        t.table() shouldBe listOf(
            listOf("1", "/m/1", UPLOADS_GROUP_ORDER, "[\"B\",\"A\"]"),
            listOf("1", "/m/1", UPLOADS_MODE, "ALL_UPLOADS"),
            listOf("1", "/m/1", UPLOADS_SEEDED, "[\"C\",\"D\",\"E\"]"),
        )

        // "Use defaults", and empty values, leave no row
        uploads.titleMode(manga).delete()
        uploads.titleOrder(manga).set(emptyList())
        uploads.seeded(manga).isSet() shouldBe true
        uploads.titleMode(manga).isSet() shouldBe false
        uploads.preferredGroups.set(listOf("G"))
        uploads.effectiveOrder(manga) shouldBe listOf("G")
        settings.flush()
        t.table().size shouldBe 1
        preferences.all.keys shouldBe setOf("pref_neiro_uploads_preferred")
    }

    @Test
    fun `older builds' upload groups convert at the load and when a restore brings them`() = runBlocking<Unit> {
        val t = open()
        t.manga(1)
        val preferences = FakeSharedPreferences(mapOf("pref_neiro_uploads_preferred_groups" to "Alpha, Beta"))
        val settings = t.settings(preferences)
        val uploads = ChapterUploadsPreferences(AndroidPreferenceStore(preferences), settings)
        settings.all()
        uploads.preferredGroups.get() shouldBe listOf("Alpha", "Beta")

        // An older backup restored while the app runs
        preferences.edit()
            .putString("pref_neiro_uploads_preferred_groups", "Gamma")
            .putString("pref_neiro_uploads_blocked_groups", "Delta, Epsilon")
            .apply()
        preferences.awaitListeners()
        settings.flush()
        uploads.preferredGroups.get() shouldBe listOf("Gamma")
        uploads.blockedGroups.get() shouldBe setOf("Delta", "Epsilon")
        preferences.all.keys shouldBe setOf("pref_neiro_uploads_preferred", "pref_neiro_uploads_blocked")
    }

    @Test
    fun `a restored value written while the first load imports is imported after it`() = runBlocking<Unit> {
        val t = open()
        t.manga(1)
        val preferences = FakeSharedPreferences()
        val backup = SeriesSettingsBackup.encode(mapOf(Slot(a, UPLOADS_MODE) to "ONE_PER_CHAPTER"))
        // Right after the import read the preferences (the legacy move reads them first)
        preferences.afterGetAll(calls = 2) {
            AndroidPreferenceStore(preferences).getString(SeriesSettingsBackup.KEY).set(backup)
        }
        val settings = t.settings(preferences)
        settings.all().shouldBeEmpty()

        preferences.awaitListeners()
        settings.flush()
        settings.get(a, UPLOADS_MODE) shouldBe "ONE_PER_CHAPTER"
        preferences.all.shouldBeEmpty()
    }

    @Test
    fun `Mihon's writes to series read the table again only when its triggers changed it`() = runBlocking<Unit> {
        val t = open()
        t.manga(1)
        t.manga(2)
        val settings = t.settings()
        settings.setNow(a, UPLOADS_MODE, "ONE_PER_CHAPTER")
        settings.setNow(b, UPLOADS_MODE, "ALL_UPLOADS")
        settings.all().size shouldBe 2
        val reads = settings.reads

        repeat(1000) { i ->
            if (i % 2 == 0) {
                t.manga(null, url = "/x/$i")
            } else {
                t.exec("UPDATE manga SET remote_title = ? WHERE id = 1", "Title $i")
            }
            t.driver.notifyListeners("manga")
        }
        settings.flush()
        settings.reads shouldBe reads

        // A source migrator's move carries a row
        MigratorStore(t.db, ReadingLog(t.db), DownloadIndex(t.db)).move(1, mapOf(2L to "/m/moved"))
        settings.flush()
        settings.reads shouldBe reads + 1
        settings.get(SeriesKey(1, "/m/moved"), UPLOADS_MODE) shouldBe "ALL_UPLOADS"

        // Clear database deletes 502 series, two of them with rows: one read
        t.database.mangaQueries.deleteNonLibraryManga(listOf(1L), 0L)
        settings.flush()
        settings.reads shouldBe reads + 2
        settings.all().shouldBeEmpty()
    }

    @Test
    fun `a copy that changes nothing isn't written, nor read again`() = runBlocking<Unit> {
        val t = open()
        t.manga(1)
        t.manga(2)
        val settings = t.settings()
        settings.setNow(a, UPLOADS_MODE, "ALL_UPLOADS")
        settings.setNow(b, UPLOADS_MODE, "ALL_UPLOADS")
        settings.all().size shouldBe 2
        val reads = settings.reads
        settings.copy(a, b, UPLOADS_MODE)
        settings.copy(a, b, CHAPTERS_LOCKED)
        settings.flush()
        settings.reads shouldBe reads
        t.table().size shouldBe 2

        settings.setNow(a, UPLOADS_MODE, "ONE_PER_CHAPTER")
        settings.copy(a, b, UPLOADS_MODE)
        settings.flush()
        settings.get(b, UPLOADS_MODE) shouldBe "ONE_PER_CHAPTER"
    }

    @Test
    fun `a failed load is tried again at the next read, and a backup fails instead of leaving settings out`() =
        runBlocking<Unit> {
            val t = open()
            t.manga(1)
            t.exec("DROP TABLE neiro_series_setting")
            val settings = t.settings()
            settings.get(a, UPLOADS_MODE) shouldBe null
            shouldThrow<SQLException> { settings.allForBackup() }

            t.exec(NeiroTables.SeriesSetting.create)
            t.exec("INSERT INTO neiro_series_setting VALUES (1, '/m/1', 'uploads_mode', 'ONE_PER_CHAPTER')")
            settings.get(a, UPLOADS_MODE) shouldBe "ONE_PER_CHAPTER"
            settings.allForBackup() shouldBe mapOf(Slot(a, UPLOADS_MODE) to "ONE_PER_CHAPTER")
        }

    @Test
    fun `a failed write is logged and undone, and the writes after it go through`() = runBlocking<Unit> {
        val t = open()
        t.manga(1)
        t.manga(2)
        val settings = t.settings()
        // On the writer, where every write runs
        t.exec(
            "CREATE TEMP TRIGGER test_refuse BEFORE INSERT ON main.neiro_series_setting WHEN NEW.value = 'bad' " +
                "BEGIN SELECT RAISE(ABORT, 'refused'); END",
        )
        settings.get(a, UPLOADS_MODE) shouldBe null
        val held = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        // The writer held, so the refusal can't come before the value is read
        val holder = launch(Dispatchers.IO) {
            t.database.transaction {
                held.complete(Unit)
                runBlocking { release.await() }
            }
        }
        held.await()
        settings.set(a, UPLOADS_MODE, "bad")
        settings.set(b, UPLOADS_MODE, "ALL_UPLOADS")
        settings.get(a, UPLOADS_MODE) shouldBe "bad"
        release.complete(Unit)
        holder.join()
        settings.flush()

        settings.get(a, UPLOADS_MODE) shouldBe null
        settings.get(b, UPLOADS_MODE) shouldBe "ALL_UPLOADS"
        shouldThrow<SQLException> { settings.setNow(a, UPLOADS_MODE, "bad") }
        settings.setNow(a, UPLOADS_MODE, "ONE_PER_CHAPTER")
        t.table() shouldBe listOf(
            listOf("1", "/m/1", UPLOADS_MODE, "ONE_PER_CHAPTER"),
            listOf("1", "/m/2", UPLOADS_MODE, "ALL_UPLOADS"),
        )
    }

    @Test
    fun `a backup fails when the queued writes don't finish in time`() = runBlocking<Unit> {
        val t = open()
        t.manga(1)
        val settings = t.settings(flushTimeout = 200.milliseconds)
        settings.get(a, UPLOADS_MODE) shouldBe null
        val held = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        // A transaction holding the writer, on a thread of its own
        val holder = launch(Dispatchers.IO) {
            t.database.transaction {
                held.complete(Unit)
                runBlocking { release.await() }
            }
        }
        held.await()
        settings.set(a, UPLOADS_MODE, "ONE_PER_CHAPTER")
        shouldThrow<IllegalStateException> { settings.allForBackup() }

        release.complete(Unit)
        holder.join()
        settings.flush()
        settings.allForBackup() shouldBe mapOf(Slot(a, UPLOADS_MODE) to "ONE_PER_CHAPTER")
    }

    @Test
    fun `going to the background returns at once with no write queued, even behind a running reload`() =
        runBlocking<Unit> {
            val t = open()
            t.manga(1)
            val settings = t.settings()
            settings.get(a, UPLOADS_MODE) shouldBe null
            val held = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            // A transaction holding the writer
            val holder = launch(Dispatchers.IO) {
                t.database.transaction {
                    held.complete(Unit)
                    runBlocking { release.await() }
                }
            }
            held.await()
            // Mihon wrote series: the worker's reload waits for the writer
            t.driver.notifyListeners("manga")
            delay(200.milliseconds)

            try {
                measureTime { settings.flushBlocking(10.seconds) } shouldBeLessThan 1.seconds
                settings.set(a, UPLOADS_MODE, "ONE_PER_CHAPTER")
                measureTime { settings.flushBlocking(300.milliseconds) } shouldBeGreaterThanOrEqualTo 300.milliseconds
            } finally {
                release.complete(Unit)
            }
            holder.join()
            settings.flushBlocking(10.seconds)
            t.table() shouldBe listOf(listOf("1", "/m/1", UPLOADS_MODE, "ONE_PER_CHAPTER"))
        }

    @Test
    fun `a read right after a write sees it while the copy reloads`() = runBlocking<Unit> {
        val t = open()
        t.manga(1)
        t.manga(2)
        val settings = t.settings()
        settings.get(a, UPLOADS_MODE) shouldBe null
        val reloads = launch(Dispatchers.IO) {
            repeat(100) { i ->
                settings.setNow(b, UPLOADS_GROUP_ORDER, "[\"$i\"]")
                // The triggers delete series 2's row: the copy is read again
                t.exec("DELETE FROM manga WHERE id = 2")
                t.driver.notifyListeners("manga")
                t.manga(2)
            }
        }
        var i = 0
        while (reloads.isActive) {
            settings.set(a, UPLOADS_MODE, "v$i")
            settings.get(a, UPLOADS_MODE) shouldBe "v$i"
            if (++i % 20 == 0) settings.flush()
        }
        reloads.join()
        settings.flush()
        settings.get(a, UPLOADS_MODE) shouldBe "v${i - 1}"
        settings.reads shouldBeGreaterThan 50
    }

    @Test
    fun `a backup value of a later format stays for a later build`() = runBlocking<Unit> {
        val t = open()
        t.manga(1)
        val value = """{"format":2,"series":[{"source":1,"url":"/m/1","settings":{"uploads_mode":"X"}}],"more":[]}"""
        val preferences = FakeSharedPreferences(mapOf(SeriesSettingsBackup.KEY to value))
        t.settings(preferences).all().shouldBeEmpty()
        preferences.all shouldBe mapOf(SeriesSettingsBackup.KEY to value)
        t.table().shouldBeEmpty()
    }

    /** Mihon's app preferences for a backup, as `PreferenceBackupCreator.createApp` makes them. */
    private fun appPreferences(preferences: FakeSharedPreferences) = PreferenceBackupCreator(
        mockk(),
        AndroidPreferenceStore(preferences),
    ).createApp(includePrivatePreferences = false)

    private fun protoRoundTrip(preferences: List<BackupPreference>): List<BackupPreference> {
        val bytes = ProtoBuf.encodeToByteArray(
            Backup.serializer(),
            Backup(emptyList(), backupPreferences = preferences),
        )
        return ProtoBuf.decodeFromByteArray(Backup.serializer(), bytes).backupPreferences
    }

    /**
     * Mihon's own `PreferenceRestorer.restorePreferences` for the app preferences. Private, so called by reflection:
     * its public `restoreApp` also schedules Mihon's workers, which needs WorkManager.
     */
    private suspend fun restore(backup: List<BackupPreference>, preferences: FakeSharedPreferences) {
        val store = AndroidPreferenceStore(preferences)
        val restorer = PreferenceRestorer(mockk(), mockk(), store)
        val restorePreferences = PreferenceRestorer::class.declaredFunctions.single { it.name == "restorePreferences" }
        restorePreferences.isAccessible = true
        val (self, toRestore, preferenceStore) = restorePreferences.parameters
        restorePreferences.callSuspendBy(mapOf(self to restorer, toRestore to backup, preferenceStore to store))
    }
}
