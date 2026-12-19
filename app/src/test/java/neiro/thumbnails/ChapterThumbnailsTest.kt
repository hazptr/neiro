package neiro.thumbnails

import eu.kanade.tachiyomi.data.coil.ChapterThumbnailImage
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.spyk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import neiro.db.TestDatabase
import neiro.series.FakeSharedPreferences
import neiro.series.SeriesSettings
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.domain.chapter.model.ChapterThumbnail
import tachiyomi.domain.manga.model.Manga
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.seconds

class ChapterThumbnailsTest {

    @Test
    fun `a title without a choice follows the default`() {
        ChapterThumbnails.shown("", default = true) shouldBe true
        ChapterThumbnails.shown("", default = false) shouldBe false
        ChapterThumbnails.shown("unknown", default = true) shouldBe true
    }

    @Test
    fun `a title's own choice wins over the default`() {
        ChapterThumbnails.shown(ChapterThumbnails.HIDDEN, default = true) shouldBe false
        ChapterThumbnails.shown(ChapterThumbnails.SHOWN, default = false) shouldBe true
    }

    @Test
    fun `a choice equal to the default is not kept`() {
        ChapterThumbnails.choiceFor(shown = true, default = true) shouldBe ""
        ChapterThumbnails.choiceFor(shown = false, default = false) shouldBe ""
        ChapterThumbnails.choiceFor(shown = false, default = true) shouldBe ChapterThumbnails.HIDDEN
        ChapterThumbnails.choiceFor(shown = true, default = false) shouldBe ChapterThumbnails.SHOWN
    }

    @Test
    fun `only chapters with a thumbnail get an image, and only while shown`() {
        val thumbnail = ChapterThumbnail("https://example.test/c1.jpg", 0.7)
        ChapterThumbnails.image(3L, thumbnail, shown = true) shouldBe
            ChapterThumbnailImage(3L, "https://example.test/c1.jpg")
        ChapterThumbnails.image(3L, thumbnail, shown = false) shouldBe null
        ChapterThumbnails.image(3L, null, shown = true) shouldBe null
    }

    private val inLibrary = manga(1)
    private val hiddenInLibrary = manga(2)
    private val browsed = manga(3)
    private val hiddenBrowsed = manga(4)
    private val current = manga(5)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val opened = mutableListOf<TestDatabase>()

    @AfterEach
    fun tearDown() {
        scope.cancel()
        opened.forEach { it.close() }
    }

    /** The five titles in the database, [inLibrary] and [hiddenInLibrary] in the library. */
    private fun database() = TestDatabase().also { t ->
        opened += t
        runBlocking {
            listOf(inLibrary, hiddenInLibrary, browsed, hiddenBrowsed, current).forEach {
                t.manga(it.id, url = it.url, source = it.source, favorite = it == inLibrary || it == hiddenInLibrary)
            }
        }
    }

    private fun TestDatabase.settings(preferences: FakeSharedPreferences = FakeSharedPreferences()) =
        SeriesSettings(db, preferences, scope, { false })

    private fun TestDatabase.preferences(
        appPreferences: FakeSharedPreferences = FakeSharedPreferences(),
        settings: SeriesSettings = settings(appPreferences),
    ) = ChapterThumbnailPreferences(appPreferences, settings)

    /** The library: [inLibrary] has no choice, [hiddenInLibrary] and [hiddenBrowsed] hid theirs, default on. */
    private fun preferences(
        t: TestDatabase = database(),
        settings: SeriesSettings = t.settings(),
    ) = t.preferences(settings = settings).apply {
        setShown(hiddenInLibrary, false)
        setShown(hiddenBrowsed, false)
    }

    private fun ChapterThumbnailPreferences.shownByTitle() =
        listOf(inLibrary, hiddenInLibrary, browsed, hiddenBrowsed, current).map(::isShown)

    private suspend fun TestDatabase.choices() =
        rows("SELECT url, value FROM neiro_series_setting WHERE name = 'chapter_thumbnails' ORDER BY url", 2)
            .associate { it[0] to it[1] }

    @Test
    fun `a choice equal to the default is not stored`() = runBlocking<Unit> {
        val t = database()
        val settings = t.settings()
        val preferences = preferences(t, settings)
        preferences.title(hiddenInLibrary).get() shouldBe ChapterThumbnails.HIDDEN
        preferences.setShown(hiddenInLibrary, true)
        preferences.title(hiddenInLibrary).isSet() shouldBe false
        settings.flush()
        t.choices() shouldBe mapOf(hiddenBrowsed.url to ChapterThumbnails.HIDDEN)
    }

    @Test
    fun `set as default without apply to existing keeps library titles as they are`() = runBlocking<Unit> {
        val t = database()
        val preferences = preferences(t)
        preferences.setShown(current, false)
        preferences.setAsDefault(current, applyToExisting = false)

        preferences.shownByDefault.get() shouldBe false
        // Library titles keep showing what they did; browsed titles without a choice follow the new default
        preferences.shownByTitle() shouldBe listOf(true, false, false, false, false)
        preferences.title(inLibrary).get() shouldBe ChapterThumbnails.SHOWN
        // Choices now equal to the default and the title's own choice aren't stored
        preferences.title(hiddenInLibrary).isSet() shouldBe false
        preferences.title(hiddenBrowsed).isSet() shouldBe false
        preferences.title(current).isSet() shouldBe false
        t.choices() shouldBe mapOf(inLibrary.url to ChapterThumbnails.SHOWN)
    }

    @Test
    fun `set as default with apply to existing makes library titles follow it`() = runBlocking<Unit> {
        val t = database()
        val preferences = preferences(t)
        preferences.setAsDefault(current, applyToExisting = true)

        preferences.shownByDefault.get() shouldBe true
        // The library's choice goes; a browsed title's choice stays
        preferences.shownByTitle() shouldBe listOf(true, true, true, false, true)
        preferences.title(hiddenInLibrary).isSet() shouldBe false
        preferences.title(hiddenBrowsed).get() shouldBe ChapterThumbnails.HIDDEN
        t.choices() shouldBe mapOf(hiddenBrowsed.url to ChapterThumbnails.HIDDEN)
    }

    @Test
    fun `set as default to off with apply to existing turns the library off`() = runBlocking<Unit> {
        val t = database()
        val preferences = preferences(t)
        preferences.setShown(current, false)
        preferences.setAsDefault(current, applyToExisting = true)

        preferences.shownByTitle() shouldBe listOf(false, false, false, false, false)
        preferences.title(inLibrary).isSet() shouldBe false
        t.choices() shouldBe emptyMap()
    }

    @Test
    fun `set as default with an unchanged default pins nothing`() = runBlocking<Unit> {
        val t = database()
        val preferences = preferences(t)
        preferences.setAsDefault(current, applyToExisting = false)

        preferences.shownByTitle() shouldBe listOf(true, false, true, false, true)
        preferences.title(inLibrary).isSet() shouldBe false
        t.choices() shouldBe mapOf(
            hiddenInLibrary.url to ChapterThumbnails.HIDDEN,
            hiddenBrowsed.url to ChapterThumbnails.HIDDEN,
        )
    }

    @Test
    fun `reset makes the title follow the default`() {
        val preferences = preferences()
        preferences.reset(hiddenInLibrary)
        preferences.isShown(hiddenInLibrary) shouldBe true
    }

    @Test
    fun `set as default runs after the choices set before it and reads the table again`() = runBlocking<Unit> {
        val t = database()
        val settings = t.settings()
        val preferences = t.preferences(settings = settings)
        // Loaded
        settings.all()
        val reads = settings.reads
        // Not in the table yet when set as default is queued
        preferences.setShown(hiddenInLibrary, false)
        preferences.setShown(current, false)
        preferences.setAsDefault(current, applyToExisting = false)

        settings.reads shouldBe reads + 1
        preferences.shownByTitle() shouldBe listOf(true, false, false, false, false)
        t.choices() shouldBe mapOf(inLibrary.url to ChapterThumbnails.SHOWN)
        // What the copy holds is what a new start reads
        t.preferences(settings = t.settings()).title(inLibrary).get() shouldBe ChapterThumbnails.SHOWN
    }

    @Test
    fun `set as default that can't change the choices leaves the default as it was`() = runBlocking<Unit> {
        val t = database()
        val preferences = preferences(t)
        preferences.setShown(current, false)
        t.exec(
            "CREATE TEMP TRIGGER test_refuse BEFORE DELETE ON main.neiro_series_setting " +
                "BEGIN SELECT RAISE(ABORT, 'refused'); END",
        )
        preferences.setAsDefault(current, applyToExisting = true)

        preferences.shownByDefault.get() shouldBe true
        preferences.shownByTitle() shouldBe listOf(true, false, true, false, false)
        t.choices().size shouldBe 3
    }

    @Test
    fun `set as default whose read afterwards fails still changes both, and the next read loads the table`() =
        runBlocking<Unit> {
            val t = database()
            val failRead = AtomicBoolean(false)
            val db = spyk(t.db)
            coEvery { db.generation(any()) } coAnswers {
                if (failRead.getAndSet(false)) throw IllegalStateException("test") else callOriginal()
            }
            val settings = SeriesSettings(db, FakeSharedPreferences(), scope, { false })
            val preferences = preferences(t, settings)
            preferences.setShown(current, false)
            settings.flush()
            // Loaded, so the read that fails is the one after the update
            settings.all()
            val reads = settings.reads
            failRead.set(true)
            preferences.setAsDefault(current, applyToExisting = false)

            failRead.get() shouldBe false
            preferences.shownByDefault.get() shouldBe false
            t.choices() shouldBe mapOf(inLibrary.url to ChapterThumbnails.SHOWN)
            preferences.shownByTitle() shouldBe listOf(true, false, false, false, false)
            settings.reads shouldBe reads + 1
        }

    @Test
    fun `set as default whose caller is cancelled changes both`() = runBlocking<Unit> {
        val t = database()
        val settings = t.settings()
        val preferences = preferences(t, settings)
        preferences.setShown(current, false)
        settings.flush()
        val held = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        // A transaction holding the writer, so the update waits
        val holder = launch(Dispatchers.IO) {
            t.database.transaction {
                held.complete(Unit)
                runBlocking { release.await() }
            }
        }
        held.await()
        val caller = launch(Dispatchers.IO) { preferences.setAsDefault(current, applyToExisting = false) }
        delay(300)
        caller.cancel()
        release.complete(Unit)
        holder.join()
        caller.join()

        preferences.shownByDefault.get() shouldBe false
        t.choices() shouldBe mapOf(inLibrary.url to ChapterThumbnails.SHOWN)
        preferences.shownByTitle() shouldBe listOf(true, false, false, false, false)
    }

    @Test
    fun `set as default failing after its last statement changes neither`() = runBlocking<Unit> {
        val t = database()
        val failCommit = AtomicBoolean(false)
        val db = spyk(t.db)
        coEvery { db.transaction<Any?>(any()) } coAnswers {
            if (failCommit.getAndSet(false)) {
                val block = firstArg<suspend () -> Any?>()
                t.db.transaction {
                    block()
                    throw IllegalStateException("test")
                }
            } else {
                callOriginal()
            }
        }
        val settings = SeriesSettings(db, FakeSharedPreferences(), scope, { false })
        val preferences = preferences(t, settings)
        preferences.setShown(current, false)
        settings.flush()
        // Loaded, so the transaction that fails is the update's
        settings.all()
        val before = t.choices()
        failCommit.set(true)
        preferences.setAsDefault(current, applyToExisting = false)

        failCommit.get() shouldBe false
        preferences.shownByDefault.get() shouldBe true
        t.choices() shouldBe before
        preferences.shownByTitle() shouldBe listOf(true, false, true, false, false)
    }

    @Test
    fun `set as default commits the default inside the transaction, and observers hear of it`() = runBlocking<Unit> {
        val t = database()
        val appPreferences = FakeSharedPreferences()
        val settings = t.settings(appPreferences)
        val preferences = t.preferences(appPreferences, settings)
        preferences.setShown(hiddenInLibrary, false)
        preferences.setShown(current, false)
        settings.flush()
        // As the Neiro settings screen's switch reads it, through Mihon's store over the same preferences
        val observed = AndroidPreferenceStore(appPreferences).getBoolean(ChapterThumbnailPreferences.DEFAULT_KEY, true)
        val heard = CompletableDeferred<Boolean>()
        val observer = launch(Dispatchers.IO) { observed.changes().collect { if (!it) heard.complete(it) } }
        delay(100)
        val commits = appPreferences.commits
        preferences.setAsDefault(current, applyToExisting = false)

        appPreferences.commits shouldBe commits + 1
        appPreferences.getBoolean(ChapterThumbnailPreferences.DEFAULT_KEY, true) shouldBe false
        t.choices() shouldBe mapOf(inLibrary.url to ChapterThumbnails.SHOWN)
        withTimeout(5.seconds) { heard.await() } shouldBe false
        observer.cancel()
    }

    @Test
    fun `set as default whose default can't be committed changes neither`() = runBlocking<Unit> {
        val t = database()
        val appPreferences = FakeSharedPreferences()
        val settings = t.settings(appPreferences)
        val preferences = t.preferences(appPreferences, settings)
        preferences.setShown(hiddenInLibrary, false)
        preferences.setShown(current, false)
        settings.flush()
        val before = t.choices()
        appPreferences.failCommits = true
        preferences.setAsDefault(current, applyToExisting = false)
        appPreferences.failCommits = false

        t.choices() shouldBe before
        preferences.shownByDefault.get() shouldBe true
        preferences.shownByTitle() shouldBe listOf(true, false, true, true, false)
    }

    @Test
    fun `older builds' choices are imported, the default stays a preference`() = runBlocking<Unit> {
        val t = database()
        val appPreferences = FakeSharedPreferences(
            mapOf(
                ChapterThumbnailPreferences.DEFAULT_KEY to false,
                "neiro_chapter_thumbnails_7_/series/1" to ChapterThumbnails.SHOWN,
                "neiro_chapter_thumbnails_7_/series/2" to ChapterThumbnails.HIDDEN,
                // Unreadable values and a title not in the database go without a row
                "neiro_chapter_thumbnails_7_/series/3" to "",
                "neiro_chapter_thumbnails_7_/series/4" to true,
                "neiro_chapter_thumbnails_7_/series/9" to ChapterThumbnails.SHOWN,
            ),
        )
        val preferences = t.preferences(appPreferences)

        preferences.shownByTitle() shouldBe listOf(true, false, false, false, false)
        t.choices() shouldBe mapOf(
            inLibrary.url to ChapterThumbnails.SHOWN,
            hiddenInLibrary.url to ChapterThumbnails.HIDDEN,
        )
        appPreferences.all shouldBe mapOf(ChapterThumbnailPreferences.DEFAULT_KEY to false)
    }

    @Test
    fun `a restored choice reaches the title on screen`() = runBlocking<Unit> {
        val t = database()
        val appPreferences = FakeSharedPreferences()
        val preferences = t.preferences(appPreferences)
        preferences.isShown(browsed) shouldBe true
        val shown = preferences.shownChanges(browsed)
        shown.first() shouldBe true

        AndroidPreferenceStore(appPreferences).getString("neiro_chapter_thumbnails_7_/series/3")
            .set(ChapterThumbnails.HIDDEN)
        appPreferences.awaitListeners()
        withTimeout(5.seconds) { shown.first { !it } }
        appPreferences.all.shouldBeEmpty()
    }

    @Test
    fun `Clear database drops the removed titles' choices`() = runBlocking<Unit> {
        val t = database()
        val settings = t.settings()
        val preferences = preferences(t, settings)
        settings.flush()

        t.database.mangaQueries.deleteNonLibraryManga(listOf(7L), 0L)
        settings.flush()

        t.choices() shouldBe mapOf(hiddenInLibrary.url to ChapterThumbnails.HIDDEN)
        // Same title browsed again: it follows the default
        t.manga(null, url = hiddenBrowsed.url, source = 7)
        preferences.isShown(hiddenBrowsed) shouldBe true
    }

    private fun manga(id: Long) =
        Manga.create().copy(id = id, source = 7L, url = "/series/$id")
}
