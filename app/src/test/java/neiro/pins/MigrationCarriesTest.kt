package neiro.pins

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import mihon.core.common.MangaOrdinal
import neiro.details.Edit
import neiro.details.SeriesEdits
import neiro.downloads.Crash
import neiro.library.SeriesKey
import neiro.migration.MigrationRun
import neiro.readinglog.Sitting
import neiro.series.SeriesSettings
import neiro.series.StoredSet.encode
import neiro.track.Pick
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import tachiyomi.domain.track.model.Track
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * What a series brings along to its row at another source: by Migrate, by Copy, by a Migrate the app was killed in and
 * finished at the next start, and by a source migrator that finds the series there already.
 */
@ExtendWith(PinnedApp.Phone::class)
class MigrationCarriesTest {

    /** No way takes these along. */
    private val stay = SETTINGS.keys + BY_ROW + setOf("groups left out", "history")

    /** The old series with four chapters, read up to 1 and 3, and the new one with five. */
    private suspend fun PinnedApp.prepare(downloads: Int = 1) {
        twoSources()
        chapter(11, OLD, 1) { copy(read = true) }
        chapter(12, OLD, 2) { copy(bookmark = true) }
        chapter(13, OLD, 3) { copy(read = true) }
        chapter(14, OLD, 4) { copy(lastPageRead = 5) }
        (1..5).forEach { chapter(20L + it, NEW, it) }
        fill(OLD)
        downloaded(OLD_FOLDER, *(1..downloads).map { "Chapter $it" }.toTypedArray())
    }

    /** Whether the last [killedAt] left the move written down. */
    private var isOpen = false

    /** Kills the app at the storage's change [at] of a Migrate, and starts it again; whether it got that far. */
    private suspend fun PinnedApp.killedAt(at: Int, sourcesLoad: Boolean = true): Boolean {
        storage.crashAt = storage.ops + at
        now.migrate(OLD, NEW)
        val isKilled = storage.ops > storage.crashAt
        isOpen = data.column("SELECT entry FROM neiro_open_journal").isNotEmpty()
        restart(sourcesLoad)
        return isKilled
    }

    @Test
    fun `Migrate takes along all but eleven settings, groups left out, history and what is of the source`() = pinned {
        prepare()
        val had = belongings(OLD)
        now.migrate(OLD, NEW)
        lost(had, NEW) shouldBe stay
        now.manga(OLD).favorite shouldBe false
    }

    @Test
    fun `a chapter without a number isn't read because others are`() = pinned {
        prepare()
        // As the database of older versions has it
        val none = MangaOrdinal("-2")
        chapter(15, OLD, 9) { copy(number = none, bookmark = true) }
        chapter(26, NEW, 9) { copy(number = none) }
        now.migrate(OLD, NEW)
        now.chapter(23).read shouldBe true
        now.chapter(26).read shouldBe false
        now.chapter(26).bookmark shouldBe false
    }

    @Test
    fun `Copy takes along the same but the reading log, and is new in the library`() = pinned {
        prepare()
        val had = belongings(OLD)
        now.migrate(OLD, NEW, isCopy = true)
        lost(had, NEW) shouldBe stay + setOf("library since", "reading log")
        now.manga(NEW).favorite shouldBe true
        lost(had, OLD) shouldBe emptySet()
    }

    @Test
    fun `a Migrate finished after a kill takes along as much`() = pinned {
        prepare()
        val had = belongings(OLD)
        // Once the file is there, and before the library is changed
        killedAt(7) shouldBe true
        storage.names(NEW_FOLDER) shouldBe listOf("Chapter 1")
        lost(had, NEW) shouldBe stay
        now.manga(OLD).favorite shouldBe false
        now.messages() shouldBe 1
    }

    @Test
    fun `a Migrate is finished after a kill before the series settings are read, and those say what it brought`() =
        pinned {
            prepare()
            killedAt(7) shouldBe true
            now.settings.reads shouldBe 0
            now.manga(NEW).favorite shouldBe true
            (LOCKED + TRACKING.filterKeys { it.startsWith("track") }).forEach { (name, value) ->
                now.settings.get(SeriesKey.of(now.manga(NEW)), name) shouldBe
                    value
            }
        }

    @Test
    fun `a Migrate is finished after a kill without the sources`() = pinned {
        prepare()
        killedAt(7, sourcesLoad = false) shouldBe true
        now.manga(NEW).favorite shouldBe true
    }

    @Test
    fun `a move whose record is lost is finished before the sources are there`() = pinned {
        prepare(downloads = 0)
        chapter(16, OLD, 9)
        downloaded(OLD_FOLDER, "Chapter 9")
        storage.crashAt = storage.ops + 7
        now.migrate(OLD, NEW)
        storage.names(OLD_FOLDER) shouldBe emptyList()
        data.exec("DELETE FROM neiro_open_journal")
        restart()
        now.chaptersOf(NEW).filter { it.number == MangaOrdinal("9") }.map { it.url } shouldBe listOf("/c16#$OLD_SOURCE")
    }

    @Test
    fun `a source migrator's merge leaves out the list settings if the series is in the library there`() = pinned {
        prepare()
        data.exec("UPDATE manga SET user_favorite_at = 2000 WHERE id = ?", NEW)
        val had = belongings(OLD)
        now.sourceMigrates(listOf(OLD), NEW_SOURCE, "/$NEW")
        lost(had, NEW) shouldBe stay + LOCKED.keys +
            setOf("library since", "list settings", "reader settings")
        now.manga(OLD).favorite shouldBe false
    }

    @Test
    fun `a source migrator's merge onto a row outside the library takes list settings along too`() = pinned {
        prepare()
        val had = belongings(OLD)
        now.sourceMigrates(listOf(OLD), NEW_SOURCE, "/$NEW")
        lost(had, NEW) shouldBe stay
    }

    @Test
    fun `what was said of the new one's tracking is written over by Migrate and kept by a source migrator`() {
        suspend fun PinnedApp.ownTracking() {
            prepare()
            now.auto.track(OLD, listOf(Pick(2, "78")))
            now.auto.track(NEW, listOf(Pick(1, "79")))
            now.tracks.upsert(Track(0, NEW, 2, 600, null, "Ember Peak", 0.0, 1.0, 0, 0, 1, 7.0, "", null, null, false))
            val key = SeriesKey.of(now.manga(NEW))
            now.settings.setNow(key, SeriesSettings.TRACKING_SCORE, "3")
            now.settings.setNow(key, SeriesSettings.TRACKERS_UNLINKED, encode(listOf("3")))
            now.settings.setNow(key, SeriesSettings.TRACKERS_MATCHED, encode(listOf("2:600")))
            now.settings.setNow(key, SeriesSettings.TRACKING_ASKED, encode(listOf("7")))
        }
        val names = listOf("trackers_unlinked", "trackers_matched", "tracking_score", "picked links")
        // He isn't asked about any tracker again
        val asked = encode(listOf("7", "volumes"))
        pinned {
            ownTracking()
            now.migrate(OLD, NEW)
            names.map(belongings(NEW)::get) shouldBe
                listOf(encode(listOf("1", "3")), encode(listOf("2:500")), "8", "[1 to 77, 2 to 78]")
            belongings(NEW)["tracking_asked"] shouldBe asked
        }
        pinned {
            ownTracking()
            now.sourceMigrates(listOf(OLD), NEW_SOURCE, "/$NEW")
            names.map(belongings(NEW)::get) shouldBe
                listOf(encode(listOf("1", "3")), encode(listOf("2:500", "2:600")), "3", "[1 to 79]")
            belongings(NEW)["tracking_asked"] shouldBe asked
        }
    }

    @Test
    fun `what the new one has of its own is written over by Migrate and kept by a source migrator`() {
        val own = setOf("notes", "cover", "categories")
        suspend fun PinnedApp.ownThings() {
            prepare()
            data.category(8)
            now.mangas.setMangaCategories(NEW, listOf(8))
            data.exec("UPDATE manga SET user_notes = 'Its own' WHERE id = ?", NEW)
            now.cover(NEW, "own")
        }
        pinned {
            ownThings()
            now.migrate(OLD, NEW)
            belongings(NEW).filterKeys { it in own } shouldBe
                mapOf("notes" to "A note", "cover" to "cover", "categories" to "5, 6")
        }
        pinned {
            ownThings()
            now.sourceMigrates(listOf(OLD), NEW_SOURCE, "/$NEW")
            belongings(NEW).filterKeys { it in own } shouldBe
                mapOf("notes" to "Its own", "cover" to "own", "categories" to "5, 6, 8")
        }
    }

    @Test
    fun `Migrate marks everything up to the last one read, and drops the page and marks of the new one`() {
        listOf(false, true).forEach { isCopy ->
            pinned {
                prepare()
                data.exec("UPDATE chapter SET user_bookmark = 1 WHERE id IN (21, 25)")
                now.migrate(OLD, NEW, isCopy)
                marks(NEW) shouldBe listOf("1 read", "2 read marked", "3 read", "4", "5 marked")
                now.chaptersOf(NEW).associate { it.id to it.dateFetch.toEpochMilliseconds() } shouldBe
                    mapOf(21L to 11L, 22L to 12L, 23L to 13L, 24L to 14L, 25L to 25L)
                marks(OLD) shouldBe listOf("1 read", "2 marked", "3 read", "4 p5")
            }
        }
    }

    @Test
    fun `a source migrator marks chapter by chapter, with the page`() = pinned {
        prepare()
        data.exec("UPDATE chapter SET user_bookmark = 1 WHERE id IN (21, 25)")
        now.sourceMigrates(listOf(OLD), NEW_SOURCE, "/$NEW")
        marks(NEW) shouldBe listOf("1 read marked", "2 marked", "3 read", "4 p5", "5 marked")
    }

    @Test
    fun `Migrate takes the downloads, Copy copies them, a source migrator leaves them behind`() {
        pinned {
            prepare(downloads = 2)
            now.migrate(OLD, NEW)
            storage.names(NEW_FOLDER) shouldContainExactlyInAnyOrder listOf("Chapter 1", "Chapter 2")
            storage.names("") shouldBe listOf("Moonrise (EN)")
            now.downloaded(NEW) shouldBe setOf(21L, 22L)
            now.downloaded(OLD) shouldBe emptySet()
        }
        pinned {
            prepare(downloads = 2)
            now.migrate(OLD, NEW, isCopy = true)
            now.downloaded(NEW) shouldBe setOf(21L, 22L)
            now.downloaded(OLD) shouldBe setOf(11L, 12L)
        }
        pinned {
            prepare(downloads = 2)
            now.sourceMigrates(listOf(OLD), NEW_SOURCE, "/$NEW")
            storage.names(OLD_FOLDER) shouldBe listOf("Chapter 1", "Chapter 2")
            now.downloaded(NEW) shouldBe emptySet()
            now.messages() shouldBe 1
        }
    }

    /**
     * Killed at each change of the storage in turn: every download is with one of the two and none is lost. Until the
     * move is written down nothing has begun; from then on the new one is in the library with all it takes along, and the
     * old one too while that has downloads.
     */
    @Test
    fun `killed at any point a migration has all of it or nothing, and the files are whole`() {
        val ends = ArrayList<String>()
        var isKilled = true
        for (at in generateSequence(0) { it + 1 }.takeWhile { isKilled }) {
            pinned {
                prepare(downloads = 2)
                isKilled = killedAt(at)
                withClue("Killed at $at") {
                    val files = storage.snapshot().values.filter { it.startsWith("Chapter") }
                    files shouldContainExactlyInAnyOrder listOf("Chapter 1", "Chapter 2")
                    data.column("SELECT entry FROM neiro_open_journal") shouldBe emptyList()
                    storage.snapshot().keys.filter { ".neiro" in it } shouldBe emptyList()
                    // Killed once it is no longer written down, only folders already empty can stay
                    if (isOpen && now.downloaded(OLD).isEmpty()) storage.names("") shouldBe listOf("Moonrise (EN)")
                    if (!isKilled) storage.names("") shouldBe listOf("Moonrise (EN)")
                    val left = now.downloaded(OLD).size
                    left + now.downloaded(NEW).size shouldBe 2
                    now.manga(OLD).favorite shouldBe (left > 0)
                    val hasBegun = now.manga(NEW).favorite
                    marks(NEW) shouldBe if (hasBegun) MARKED else UNMARKED
                    belongings(NEW).keys shouldBe if (hasBegun) EVERYTHING - stay else emptySet()
                    ends += when {
                        !hasBegun -> "nothing"
                        left > 0 -> "both, $left with the old one"
                        else -> "whole"
                    }
                }
            }
        }
        // In this order, however many there are of each
        ends.distinct() shouldBe listOf(
            "nothing",
            "both, 2 with the old one",
            "both, 1 with the old one",
            "whole",
        )
    }

    @Test
    fun `a library change refused after the files moved is made at the next start`() = pinned {
        prepare(downloads = 2)
        data.exec(
            "CREATE TRIGGER full BEFORE UPDATE ON manga WHEN old.id = $OLD BEGIN SELECT RAISE(ABORT, 'full'); END",
        )
        now.migrate(OLD, NEW)
        data.exec("DROP TRIGGER full")
        // The old folder is gone with its last file
        storage.names("") shouldBe listOf("Moonrise (EN)")
        now.manga(OLD).favorite shouldBe true
        restart()
        now.manga(OLD).favorite shouldBe false
        now.manga(NEW).favorite shouldBe true
        marks(NEW) shouldBe MARKED
        now.downloaded(NEW) shouldBe setOf(21L, 22L)
        data.column("SELECT entry FROM neiro_open_journal") shouldBe emptyList()
        storage.names(NEW_FOLDER) shouldContainExactlyInAnyOrder listOf("Chapter 1", "Chapter 2")
    }

    @Test
    fun `killed without downloads nothing of the migration is there`() = pinned {
        prepare(downloads = 0)
        diesAtLibraryChange = true
        now.migrate(OLD, NEW)
        restart()
        now.manga(OLD).favorite shouldBe true
        now.manga(NEW).favorite shouldBe false
        marks(NEW) shouldBe UNMARKED
        belongings(NEW).keys shouldBe emptySet()
    }

    @Test
    fun `marks that can't be written undo a migration, with downloads and without`() {
        for (downloads in 0..1) {
            pinned {
                prepare(downloads)
                data.exec("CREATE TRIGGER full BEFORE UPDATE ON chapter BEGIN SELECT RAISE(ABORT, 'full'); END")
                now.migrate(OLD, NEW)
                data.exec("DROP TRIGGER full")
                now.manga(OLD).favorite shouldBe true
                now.manga(NEW).favorite shouldBe false
                belongings(NEW).keys shouldBe emptySet()
                storage.names(OLD_FOLDER) shouldBe listOf("Chapter 1").take(downloads)
                // The downloads that stayed too
                now.messages() shouldBe 1 + downloads
                data.column("SELECT entry FROM neiro_open_journal") shouldBe emptyList()
                now.migrate(OLD, NEW)
                now.manga(OLD).favorite shouldBe false
                marks(NEW) shouldBe MARKED
            }
        }
    }

    @Test
    fun `details reset at the new source stay reset after migrating back`() = pinned {
        twoSources()
        data.edits.change(OLD) { SeriesEdits(author = Edit("Typed")) }
        now.migrate(OLD, NEW)
        now.manga(NEW).author shouldBe "Typed"
        data.edits.change(NEW) { SeriesEdits.NONE }
        now.migrate(NEW, OLD)
        now.manga(OLD).author shouldBe null
    }

    @Test
    fun `a series in the library there keeps the details the old one hasn't edited`() = pinned {
        twoSources()
        data.exec("UPDATE manga SET user_favorite_at = 2000 WHERE id = ?", NEW)
        data.edits.change(OLD) { SeriesEdits(author = Edit("Old")) }
        data.edits.change(NEW) { SeriesEdits(author = Edit("New"), artist = Edit("New")) }
        now.migrate(OLD, NEW)
        now.manga(NEW).run { author to artist } shouldBe ("Old" to "New")
    }

    @Test
    fun `a bulk run says once how many didn't go`() = pinned {
        prepare(downloads = 0)
        data.exec("CREATE TRIGGER full BEFORE UPDATE ON manga BEGIN SELECT RAISE(ABORT, 'full'); END")
        withContext(MigrationRun()) { repeat(3) { now.migrate(OLD, NEW) } }
        now.messages() shouldBe 1
    }

    @Test
    fun `a source migrator's merge is killed with nothing of it there, and made whole by the next one`() = pinned {
        prepare()
        val had = belongings(OLD)
        diesAtLibraryChange = true
        shouldThrow<Crash> { now.sourceMigrates(listOf(OLD), NEW_SOURCE, "/$NEW") }
        restart()
        marks(NEW) shouldBe UNMARKED
        belongings(NEW).keys shouldBe emptySet()
        now.sourceMigrates(listOf(OLD), NEW_SOURCE, "/$NEW")
        lost(had, NEW) shouldBe stay
    }

    /** Has [OLD] and a second one of its source with sittings of their own, both found at [NEW]. */
    private suspend fun PinnedApp.twoToMerge() {
        twoSources()
        series(SECOND, OLD_SOURCE)
        data.exec("UPDATE manga SET user_favorite_at = 1000 WHERE id = ?", NEW)
        listOf(OLD, SECOND, NEW).forEach { id ->
            chapter(id * 10 + 1, id, 1)
            now.readingLog.record(id * 10 + 1, Sitting(Instant.fromEpochMilliseconds(id), 0, 5.minutes, 9, true))
        }
    }

    @Test
    fun `a reading log that can't be moved undoes the whole merge`() = pinned {
        twoToMerge()
        val before = data.rows("SELECT id, url FROM neiro_read_series", 2)
        data.exec(
            "CREATE TRIGGER full BEFORE DELETE ON neiro_read_series WHEN OLD.id = " +
                "(SELECT id FROM neiro_read_series WHERE source_id = $OLD_SOURCE ORDER BY id LIMIT 1) " +
                "BEGIN SELECT RAISE(ABORT, 'full'); END",
        )
        val _ = shouldThrow<Exception> { now.sourceMigrates(listOf(OLD, SECOND), NEW_SOURCE, "/$NEW") }
        data.rows("SELECT id, url FROM neiro_read_series", 2) shouldBe before
        listOf(OLD, SECOND).map { now.manga(it).favorite } shouldBe listOf(true, true)
        data.exec("DROP TRIGGER full")
        now.sourceMigrates(listOf(OLD, SECOND), NEW_SOURCE, "/$NEW")
        data.column("SELECT url FROM neiro_read_series") shouldBe listOf("/$NEW")
    }

    @Test
    fun `a cover that can't be read is left out, and that is said`() {
        for (downloads in 0..1) {
            pinned {
                prepare(downloads)
                val had = belongings(OLD)
                // There, but no file to read
                now.covers.getCustomCoverFile(OLD).apply { val _ = delete() }.mkdirs()
                now.migrate(OLD, NEW)
                lost(had, NEW) shouldBe stay + "cover"
                now.manga(OLD).favorite shouldBe false
                now.messages() shouldBe 1 + downloads
            }
        }
    }

    @Test
    fun `a library that can't be changed is said, and one whose downloads have moved is changed at the next start`() {
        for (downloads in 0..1) {
            pinned {
                prepare(downloads)
                val had = belongings(OLD)
                data.exec("CREATE TRIGGER full BEFORE UPDATE ON manga BEGIN SELECT RAISE(ABORT, 'full'); END")
                now.migrate(OLD, NEW)
                now.manga(OLD).favorite shouldBe true
                now.manga(NEW).favorite shouldBe false
                now.messages() shouldBe 1 + downloads
                data.exec("DROP TRIGGER full")
                restart()
                if (downloads > 0) lost(had, NEW) shouldBe stay else belongings(NEW).keys shouldBe emptySet()
            }
        }
    }

    @Test
    fun `a Migrate whose new series is gone at the recovery leaves the old one in the library`() {
        for (isRead in listOf(true, false)) {
            pinned {
                prepare()
                if (!isRead) data.exec("DELETE FROM neiro_read_sitting")
                if (!isRead) data.exec("DELETE FROM neiro_read_series")
                storage.crashAt = storage.ops + 7
                now.migrate(OLD, NEW)
                data.exec("DELETE FROM manga WHERE id = ?", NEW)
                restart()
                now.manga(OLD).favorite shouldBe true
                now.messages() shouldBe 0
                data.column("SELECT entry FROM neiro_open_journal") shouldBe emptyList()
            }
        }
    }

    /** What is still to be linked for [NEW], as "2 to 78 private", once [OLD] was migrated to it. */
    private suspend fun PinnedApp.picksMigrated(isMerge: Boolean): List<String> {
        if (isMerge) now.sourceMigrates(listOf(OLD), NEW_SOURCE, "/$NEW") else now.migrate(OLD, NEW)
        return now.auto.picks(NEW).first().map {
            "${it.trackerId} to ${it.id}" + (if (it.isPrivate) " private" else "") + if (it.hasFailed) " failed" else ""
        }
    }

    private suspend fun PinnedApp.keptOff(id: Long, vararg from: String) =
        now.settings.setNow(SeriesKey.of(now.manga(id)), SeriesSettings.TRACKERS_UNLINKED, encode(from.toList()))

    @Test
    fun `a source migrator links nothing where the kept one was taken off, Migrate does what was picked`() {
        for (off in listOf("2", "all")) {
            for (isMerge in listOf(true, false)) {
                pinned {
                    twoSources()
                    keptOff(NEW, off)
                    now.auto.track(OLD, listOf(Pick(2, "78")))
                    picksMigrated(isMerge) shouldBe if (isMerge) emptyList() else listOf("2 to 78")
                }
            }
        }
    }

    @Test
    fun `with one of the two private what is still to be linked is private too, or not linked`() {
        for (private in listOf(OLD, NEW)) {
            for (isMerge in listOf(true, false)) {
                pinned {
                    twoSources()
                    keptOff(private, "public")
                    // The first has no private entries
                    now.auto.track(OLD, listOf(Pick(1, "77"), Pick(2, "78")))
                    picksMigrated(isMerge) shouldBe listOf("2 to 78 private")
                }
            }
        }
    }

    @Test
    fun `with a private entry of one of the two what is still to be linked is private too, or not linked`() {
        for (private in listOf(OLD, NEW)) {
            for (isMerge in listOf(true, false)) {
                pinned {
                    twoSources()
                    now.tracks.upsert(
                        Track(
                            0, private, 3, 5, null, "Ember Peak", 0.0, 1.0, 0, 0, 1, 7.0, "", null, null,
                            private = true,
                        ),
                    )
                    now.auto.track(OLD, listOf(Pick(1, "77"), Pick(2, "78")))
                    picksMigrated(isMerge) shouldBe listOf("2 to 78 private")
                }
            }
        }
    }

    @Test
    fun `what a tracker refused gives way to what is still to be linked`() {
        for (isMerge in listOf(true, false)) {
            pinned {
                twoSources()
                now.auto.track(OLD, listOf(Pick(2, "78")))
                now.auto.track(NEW, listOf(Pick(2, "79", hasFailed = true)))
                picksMigrated(isMerge) shouldBe listOf("2 to 78")
            }
            pinned {
                twoSources()
                now.auto.track(OLD, listOf(Pick(2, "78", hasFailed = true)))
                now.auto.track(NEW, listOf(Pick(2, "79")))
                picksMigrated(isMerge) shouldBe listOf("2 to 79")
            }
        }
    }

    @Test
    fun `no tracker is shown as about to be linked where the series is linked already or kept off`() {
        for (isMerge in listOf(true, false)) {
            for (isLinked in listOf(true, false)) {
                pinned {
                    twoSources()
                    listOf(OLD, NEW).forEach { id ->
                        data.exec("UPDATE manga SET remote_trackers = ? WHERE id = ?", IDS, id)
                    }
                    now.auto.trackByIds(now.manga(OLD))
                    now.auto.pending(OLD).first().map { it.trackerId }.toSet() shouldBe setOf(1L, 2L)
                    if (isLinked) {
                        now.tracks.upsert(
                            Track(0, NEW, 2, 5, null, "Ember Peak", 0.0, 1.0, 0, 0, 1, 7.0, "", null, null, false),
                        )
                    } else {
                        keptOff(NEW, "2")
                    }
                    val _ = picksMigrated(isMerge)
                    now.auto.pending(NEW).first().map { it.trackerId } shouldBe listOf(1L)
                }
            }
        }
    }

    @Test
    fun `an unmatched download becomes a row named after the old source`() = pinned {
        prepare(downloads = 0)
        chapter(16, OLD, 9) { copy(read = true, lastPageRead = 2) }
        downloaded(OLD_FOLDER, "Chapter 9")
        now.migrate(OLD, NEW)
        val row = now.chaptersOf(NEW).single { it.number == MangaOrdinal("9") }
        row.url shouldBe "/c16#$OLD_SOURCE"
        row.read shouldBe true
        now.kept.shown(now.manga(NEW)).mapValues { it.value.origin } shouldBe mapOf(row.url to "Northwind")
        now.downloaded(NEW) shouldBe setOf(row.id)
        now.chaptersOf(OLD).size shouldBe 5
    }

    @Test
    fun `a download that may be of two stays where it is, one onto a name of two gets its own`() = pinned {
        prepare()
        downloaded(OLD_FOLDER, "Chapter 9")
        chapter(18, OLD, 9)
        chapter(19, OLD, 9)
        chapter(28, NEW, 7) { copy(name = "Chapter 1") }
        now.migrate(OLD, NEW)
        storage.names(OLD_FOLDER) shouldBe listOf("Chapter 9")
        storage.names(NEW_FOLDER) shouldBe listOf("Chapter 1_${hashOf("/c21")}")
        now.downloaded(NEW) shouldBe setOf(21L)
        // What nobody knows the chapter of holds nothing back
        now.manga(OLD).favorite shouldBe false
        restart()
        now.index.rebuild()
        now.downloaded(NEW) shouldBe setOf(21L)
    }

    @Test
    fun `the new one's group order comes from the downloads, not from the old one's`() = pinned {
        prepare(downloads = 0)
        chapter(16, OLD, 6, "Tideway")
        chapter(26, NEW, 6, "Tideway")
        downloaded(OLD_FOLDER, "Tideway_Chapter 6")
        now.migrate(OLD, NEW)
        belongings(NEW)[SeriesSettings.UPLOADS_GROUP_ORDER] shouldBe
            encode(listOf("Tideway"))
    }

    @Test
    fun `Migrate empties the queue of the old one, Copy and a source migrator leave it`() {
        pinned {
            prepare()
            now.queue(14)
            now.migrate(OLD, NEW)
            now.queued shouldBe emptyList()
        }
        pinned {
            prepare()
            now.queue(14)
            now.migrate(OLD, NEW, isCopy = true)
            now.queued shouldBe listOf(14L)
        }
        pinned {
            prepare()
            now.queue(14)
            now.sourceMigrates(listOf(OLD), NEW_SOURCE, "/$NEW")
            now.queued shouldBe listOf(14L)
        }
    }

    private companion object {
        const val SECOND = 3L

        /** What a source says of an entry's ids. */
        const val IDS = """{"myanimelist":"6","anilist":"5"}"""

        /** The new one's chapters as they are, and after a Migrate. */
        val UNMARKED = listOf("1", "2", "3", "4", "5")
        val MARKED = listOf("1 read", "2 read marked", "3 read", "4", "5")
    }
}
