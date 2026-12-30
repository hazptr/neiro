package neiro.downloads

import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import java.io.IOException
import java.util.Collections
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours

class DownloadMovesTest {

    /** A download in the origin folder: a file (an archive) or a folder of pages. */
    private class Download(
        val original: String,
        val final: String,
        val row: Boolean,
        val folder: Boolean,
        val merge: Boolean = false,
    ) {
        fun content(i: Int): Map<String, String> = if (folder) {
            mapOf("001.jpg" to "$original-a-$i", "002.jpg" to "$original-b-$i")
        } else {
            mapOf("" to "$original-$i")
        }
    }

    /** One migration's world: storage, index, rows, the two folders and their downloads. */
    private class World(
        val keep: Boolean = false,
        val crossVolume: Boolean = false,
        val sameFolder: Boolean = false,
        val downloads: List<Download> = standard,
        // Every row as soon as its file is placed, unless a test asks for a window
        val rowsEvery: Duration = Duration.ZERO,
        // Entries one after another on the test's thread, unless a test gives threads
        val parallel: CoroutineContext = EmptyCoroutineContext,
    ) {
        val raw = FakeStorage()
        val fs = CheckedMoveFs(raw)
        val journals = FakeJournals()
        val rows = FakeRows()
        val ends = FakeEnds()
        val merges = FakeMerges()
        var migration: MigrationEnd? = null
        private var ids = 0L

        val origin = if (crossVolume) FolderRef("Card", "Old") else FolderRef("Src", "Old")
        val target = if (sameFolder) origin else FolderRef("Src", "New")
        val o = "/${origin.source}/${origin.series}"
        val t = "/${target.source}/${target.series}"

        init {
            if (crossVolume) raw.otherVolumes += "/Card"
            raw.mkdirs(o)
            raw.mkdirs(t)
            downloads.forEachIndexed { i, d ->
                val content = d.content(i)
                if (d.folder) {
                    raw.putFolder(o, d.original, content.mapValues { it.value.encodeToByteArray() })
                } else {
                    raw.putFile(o, d.original, content.getValue("").encodeToByteArray())
                }
            }
        }

        fun engine() = DownloadMoves(fs, journals, rows, ends, merges, newId = {
            (++ids).toString(16).padStart(16, '0')
        }, rowsEvery = rowsEvery, parallel = parallel)

        val files = downloads.mapIndexed { i, d ->
            MoveFile(
                d.original,
                d.final,
                if (d.row) MovedRow("u$i", "Old", HiddenRow(d.original)) else null,
                match = if (d.merge) MatchedRow("u$i", "c$i") else null,
            )
        }

        suspend fun move(): List<Outcome?> = engine().move(
            Place(origin, o),
            Place(target, t),
            files,
            keep,
            emptyList(),
            SeriesRef(1, "series"),
            migration,
        )

        /** The entry (= download, all planned) an op on [name] in [folder] belongs to; null for the journal's own. */
        fun entryOf(folder: String, name: String): Int? {
            downloads.indexOfFirst { it.original == name }.takeIf { it >= 0 }?.let { return it }
            val token = Regex("""^(?: \(\d+\))?\.neiro-in-[0-9a-f]+-(\d+)""")
            return (token.find(name) ?: token.find(folder.substringAfterLast('/')))?.groupValues?.get(1)?.toInt()
        }

        suspend fun recover() {
            engine().recover(listOf(Place(origin, o), Place(target, t)).distinct())
        }

        /** The content of [name] in [folder]: a file's text under "", a folder's pages by name; null when absent. */
        fun contentOf(folder: String, name: String): Map<String, String>? {
            val entry = raw.dir(folder)?.children?.get(name) ?: return null
            return when (entry) {
                is FakeStorage.Entry.File -> mapOf("" to entry.data.decodeToString())

                is FakeStorage.Entry.Dir -> entry.children.mapValues {
                    ((it.value as? FakeStorage.Entry.File)?.data ?: ByteArray(0)).decodeToString()
                }
            }
        }

        /**
         * Every download is whole exactly once: at its origin under its own name or placed under its final name (Copy:
         * always at its origin, and at most once placed); nothing of ours is left; a row exactly for each placed row.
         */
        fun verify(clue: String, allowStray: Boolean = false) = withClue(clue) {
            downloads.forEachIndexed { i, d ->
                val content = d.content(i)
                val atOrigin = contentOf(o, d.original)
                val placed = contentOf(t, d.final)
                val strays = (raw.names(o) + raw.names(t)).filter { it.contains(IN_FLIGHT_PREFIX) }
                    .count { contentOf(o, it) == content || contentOf(t, it) == content }
                if (keep) {
                    withClue("${d.original} at its origin") { atOrigin shouldBe content }
                    if (placed != null && !(sameFolder && d.original == d.final)) placed shouldBe content
                } else if (sameFolder && d.original == d.final) {
                    atOrigin shouldBe content
                } else {
                    val found = listOf(atOrigin == content, placed == content).count { it } + strays
                    withClue("${d.original} found once (origin $atOrigin, placed $placed, strays $strays)") {
                        found shouldBe 1
                    }
                    if (atOrigin != null) atOrigin shouldBe content
                    if (placed != null) placed shouldBe content
                }
                if (d.row) {
                    val expected = if (placed == content && !(sameFolder && d.original == d.final)) 1 else null
                    withClue("row of ${d.original}") { rows.added["u$i"] shouldBe expected }
                }
                if (d.merge) {
                    val expected = if (placed == content) 1 else null
                    withClue("merge of ${d.original}") { merges.merged["u$i"] shouldBe expected }
                }
            }
            if (!allowStray) {
                withClue("leftovers") {
                    (raw.names(o) + raw.names(t)).filter { it.startsWith(".neiro-") } shouldBe emptyList()
                }
                withClue("index") { journals.entries.keys shouldBe emptySet() }
            }
        }
    }

    /**
     * Stops the move at every op it does, then recovers as after a restart: every download whole once, nothing left,
     * and a second recovery changes nothing.
     */
    private fun crashEverywhere(
        powerCut: Boolean = false,
        recoveries: Int = 1,
        configure: World.() -> Unit = {},
        afterCrash: World.() -> Unit = {},
        outcomes: Set<Outcome> = setOf(Outcome.PLACED),
        make: () -> World,
    ) {
        val dry = make().apply(configure)
        val dryOutcomes = runBlocking { dry.move() }
        dry.verify("without a crash")
        val total = dry.raw.ops
        withClue("outcomes without a crash") { outcomes shouldContainAll dryOutcomes.filterNotNull().toSet() }
        for (n in 0..total) {
            val world = make().apply(configure)
            world.raw.crashAt = n
            try {
                runBlocking { world.move() }
            } catch (_: Crash) {
            }
            world.raw.crashAt = Int.MAX_VALUE
            if (powerCut) world.raw.powerCut()
            world.afterCrash()
            repeat(recoveries) { runBlocking { world.recover() } }
            world.verify("crash at op $n of $total")
            val snapshot = world.raw.snapshot()
            val added = world.rows.added.toMap()
            val merged = world.merges.merged.toMap()
            runBlocking { world.recover() }
            withClue("second recovery after a crash at op $n") {
                world.raw.snapshot() shouldBe snapshot
                world.rows.added shouldBe added
                world.merges.merged shouldBe merged
            }
        }
    }

    @Test
    fun `a move stopped at any step ends with every download whole once`() {
        crashEverywhere { World() }
    }

    @Test
    fun `a move within one folder stopped at any step`() {
        crashEverywhere {
            World(sameFolder = true, downloads = standard + Download("Ch 9.cbz", "Ch 9.cbz", false, false))
        }
    }

    @Test
    fun `a merge in a series' folder stopped at any step merges each placed row once`() {
        crashEverywhere {
            World(
                sameFolder = true,
                downloads = listOf(
                    Download("Ch 1 abc.cbz", "Beta_Ch 1.cbz", row = false, folder = false, merge = true),
                    Download("Ch 2 def", "Beta_Ch 2", row = false, folder = true, merge = true),
                    Download("Ch 3 ghi.cbz", "Beta_Ch 3.cbz", row = false, folder = false, merge = true),
                ),
            )
        }
    }

    @Test
    fun `a match in one folder renames each file once, and merges the rows of each group of renames right after it`() {
        val downloads = (1..5).map {
            Download("Ch $it abc.cbz", "Beta_Ch $it.cbz", row = false, folder = it == 3, merge = true)
        }
        val world = World(sameFolder = true, downloads = downloads)
        val placedAtEachMerge = mutableListOf<List<String>>()
        val batches = mutableListOf<List<String>>()
        world.merges.onMatch = { matches ->
            batches += matches.map { it.match.row }
            placedAtEachMerge += downloads.filter { world.contentOf(world.t, it.final) != null }.map { it.original }
        }
        runBlocking { world.move() } shouldBe List(5) { Outcome.PLACED }
        // Renamed four at a time; the database never lags the folder by more than the group in hand
        batches shouldBe listOf(listOf("u0", "u1", "u2", "u3"), listOf("u4"))
        placedAtEachMerge shouldBe listOf(downloads.take(4), downloads).map { group -> group.map { it.original } }
        // One rename per file, plus the journal's commit (the hidden-name route took two per file)
        world.raw.renames shouldBe 6
        world.verify("one rename each")
    }

    @Test
    fun `a match in one folder merges the rows renamed within a window together, the last ones at the end`() {
        val downloads = (1..5).map {
            Download("Ch $it abc.cbz", "Beta_Ch $it.cbz", row = false, folder = false, merge = true)
        }
        val world = World(sameFolder = true, downloads = downloads, rowsEvery = 1.hours)
        val batches = mutableListOf<List<String>>()
        world.merges.onMatch = { matches ->
            // Each file is placed before its row merges
            matches.forEach { world.contentOf(world.t, it.file) shouldNotBe null }
            batches += matches.map { it.match.row }
        }
        runBlocking { world.move() } shouldBe List(5) { Outcome.PLACED }
        batches shouldBe listOf((0..4).map { "u$it" })
        world.verify("one batch")
    }

    @Test
    fun `a match stopped after its renames and before their merge merges those rows in the recovery`() {
        val world = World(
            sameFolder = true,
            downloads = (1..6).map {
                Download("Ch $it abc.cbz", "Beta_Ch $it.cbz", row = false, folder = false, merge = true)
            },
        )
        world.merges.onMatch = { matches -> if (matches.any { it.match.row == "u4" }) throw Crash() }
        try {
            runBlocking { world.move() }
        } catch (_: Crash) {
        }
        world.merges.merged shouldBe (0..3).associate { "u$it" to 1 }
        world.merges.onMatch = {}
        runBlocking { world.recover() }
        world.merges.merged shouldBe (0..5).associate { "u$it" to 1 }
        world.verify("recovered")
    }

    @Test
    fun `a merge onto a name that is taken leaves the row, and the file, as they are`() {
        val world = World(
            sameFolder = true,
            downloads = listOf(Download("Ch 1 abc.cbz", "Beta_Ch 1.cbz", row = false, folder = false, merge = true)),
        )
        world.raw.putFile(world.t, "beta_ch 1.cbz", "other".encodeToByteArray())
        runBlocking { world.move() } shouldBe listOf(null)
        world.merges.merged shouldBe emptyMap()
        world.contentOf(world.o, "Ch 1 abc.cbz") shouldBe mapOf("" to "Ch 1 abc.cbz-0")
        world.contentOf(world.t, "beta_ch 1.cbz") shouldBe mapOf("" to "other")
    }

    @Test
    fun `a merge that can't be made now keeps the journal open, and is made once later`() {
        val world = World(
            sameFolder = true,
            downloads = listOf(Download("Ch 2 abc.cbz", "Beta_Ch 2.cbz", row = false, folder = false, merge = true)),
        )
        world.merges.fail = true
        runBlocking { world.move() } shouldBe listOf(Outcome.PLACED)
        world.journals.entries.size shouldBe 1
        world.merges.fail = false
        runBlocking { world.recover() }
        runBlocking { world.recover() }
        world.merges.merged shouldBe mapOf("u0" to 1)
        world.verify("after the retry")
    }

    @Test
    fun `a move to another volume copies, then deletes the original, at any step`() {
        crashEverywhere { World(crossVolume = true) }
    }

    @Test
    fun `a copy stopped at any step never touches the original`() {
        crashEverywhere { World(keep = true) }
        crashEverywhere { World(keep = true, sameFolder = true) }
    }

    @Test
    fun `a power cut at any step loses nothing synced`() {
        crashEverywhere(powerCut = true) { World() }
        crashEverywhere(powerCut = true) { World(crossVolume = true) }
        crashEverywhere(powerCut = true) { World(keep = true) }
    }

    @Test
    fun `entry 1 is never taken for entry 10 or 12`() {
        val many = (0 until 13).map { Download("Chapter $it.cbz", "Row $it.cbz", true, it % 3 == 0) }
        crashEverywhere { World(downloads = many) }
        crashEverywhere { World(downloads = many, crossVolume = true) }
        isInFlightName(".neiro-in-J-12", "J", 1) shouldBe false
        isInFlightName(".neiro-in-J-1", "J", 1) shouldBe true
        isInFlightName(".neiro-in-J-1 (1)", "J", 1) shouldBe true
        isInFlightName(" (2).neiro-in-J-1", "J", 1) shouldBe true
        isInFlightName(" (2).neiro-in-J-10", "J", 1) shouldBe false
        isInFlightName(".neiro-in-J-10 (1)", "J", 1) shouldBe false
    }

    @Test
    fun `a rename or create landing under a deduped name is undone, or found again after a stop`() {
        // A quirk not yet met when the move stopped meets the first recovery, which then leaves it to the next
        crashEverywhere(recoveries = 2, configure = { raw.landAsVariant += downloads.map { it.final } }) { World() }
        // The hidden name landing as a variant is undone and that download stays home
        val stays = setOf(Outcome.PLACED, Outcome.ORIGIN)
        crashEverywhere(recoveries = 2, outcomes = stays, configure = {
            raw.landAsVariant += inFlightName(firstId, 0)
        }) {
            World()
        }
        crashEverywhere(recoveries = 2, outcomes = stays, configure = {
            raw.landAsVariant += inFlightName(firstId, 1)
        }) {
            World(crossVolume = true)
        }
    }

    @Test
    fun `a step that works but reports failure is found done`() {
        crashEverywhere(configure = { raw.worksButFails += 0..500 }) { World() }
        crashEverywhere(configure = { raw.worksButFails += 0..500 }) { World(crossVolume = true) }
    }

    @Test
    fun `short listings and providers that can't be asked for one name never make a download gone`() {
        crashEverywhere(recoveries = 2, afterCrash = {
            raw.probeNull = true
            raw.shortList += downloads.map { it.final } + downloads.map { it.original } +
                downloads.indices.map { inFlightName(firstId, it) }
        }) { World() }
    }

    @Test
    fun `a journal that can't be synced moves nothing`() {
        val world = World().apply { raw.syncFails = { it.startsWith(JOURNAL_PART_PREFIX) } }
        val outcomes = runBlocking { world.move() }
        outcomes shouldBe world.files.map { null }
        world.verify("journal not synced")
        world.raw.snapshot(world.t) shouldBe emptyMap()
    }

    @Test
    fun `a copy that can't be synced stays at its origin`() {
        val world = World(crossVolume = true).apply { raw.syncFails = { !it.startsWith(".neiro-journal") } }
        val outcomes = runBlocking { world.move() }
        outcomes.toSet() shouldBe setOf(Outcome.ORIGIN)
        world.verify("copies not synced")
    }

    @Test
    fun `an unsynced copy lost in a power cut before the original's delete keeps the original`() {
        val probe = World(crossVolume = true)
        runBlocking { probe.move() }
        val total = probe.raw.ops
        for (n in 0..total) {
            val world = World(crossVolume = true).apply { raw.syncLies = { !it.startsWith(".neiro-journal") } }
            world.raw.crashAt = n
            try {
                runBlocking { world.move() }
            } catch (_: Crash) {
            }
            world.raw.crashAt = Int.MAX_VALUE
            // Only a crash before an original's delete can be helped: after it, the lying sync already lost the copy
            val originalsDeleted = world.raw.deleted.any { (folder, name) ->
                folder == world.o && name.startsWith(IN_FLIGHT_PREFIX)
            }
            world.raw.powerCut()
            runBlocking { world.recover() }
            if (originalsDeleted) continue
            world.downloads.forEachIndexed { i, d ->
                withClue("crash at $n: ${d.original}") {
                    val content = d.content(i)
                    val atOrigin = world.contentOf(world.o, d.original)
                    val placed = world.contentOf(world.t, d.final)
                    (atOrigin == content || placed == content) shouldBe true
                }
            }
        }
    }

    @Test
    fun `a file that takes the final name before the rename is never replaced`() {
        val world = World().apply { raw.replaceOnRename = true }
        val engine = world.engine()
        val plan = runBlocking {
            engine.plan(Place(world.origin, world.o), Place(world.target, world.t), world.files, false, emptyList())
        }!!
        val open = runBlocking { engine.start(plan, SeriesRef(1, "series")) }!!
        world.raw.putFile(world.t, "Ch 1 abc.cbz", "foreign".encodeToByteArray())
        runBlocking { engine.run(open) }
        val settled = runBlocking { engine.finish(open) }
        settled.outcomes[0] shouldBe Outcome.STRAY
        world.contentOf(world.t, "Ch 1 abc.cbz") shouldBe mapOf("" to "foreign")
        world.raw.names(world.t).single { it.startsWith(IN_FLIGHT_PREFIX) }.let { stray ->
            world.contentOf(world.t, stray) shouldBe world.downloads[0].content(0)
        }
        world.rows.added["u0"] shouldBe null
    }

    @Test
    fun `a journal open for its target still settles once its origin folder was renamed`() {
        val world = World()
        world.raw.crashAt = 9
        try {
            runBlocking { world.move() }
        } catch (_: Crash) {
        }
        world.raw.crashAt = Int.MAX_VALUE
        // The target can't be read: the journal stays open
        world.raw.failList[world.t] = 1
        runBlocking { world.recover() }
        world.journals.entries.size shouldBe 1
        // The origin is renamed (its title changed), the index follows
        val renamed = FolderRef("Src", "Old 2")
        world.raw.dir("/Src")!!.children.let { it["Old 2"] = it.remove("Old")!! }
        runBlocking { world.engine().renamed { if (it == world.origin) renamed else it } }
        runBlocking { world.engine().recover(listOf(Place(renamed, "/Src/Old 2"), Place(world.target, world.t))) }
        world.journals.entries shouldBe emptyMap()
        world.downloads.forEachIndexed { i, d ->
            val content = d.content(i)
            (
                world.contentOf(
                    "/Src/Old 2",
                    d.original,
                ) == content || world.contentOf(world.t, d.final) == content
                ) shouldBe
                true
        }
        (world.raw.names("/Src/Old 2") + world.raw.names(world.t)).filter { it.startsWith(".neiro-") } shouldBe
            emptyList()
    }

    @Test
    fun `rows are added once, also while the journal stays open, and never again`() {
        val world = World(crossVolume = true).apply { raw.deleteFails = { it.startsWith(IN_FLIGHT_PREFIX) } }
        runBlocking { world.move() }
        world.journals.entries.size shouldBe 1
        val added = world.rows.added.toMap()
        added.values.toSet() shouldBe setOf(1)
        runBlocking { world.recover() }
        runBlocking { world.recover() }
        world.rows.added shouldBe added
        world.raw.deleteFails = { false }
        runBlocking { world.recover() }
        world.rows.added shouldBe added
        world.verify("cleanup done")
    }

    @Test
    fun `an index entry without its journal goes`() {
        val world = World()
        runBlocking { world.journals.put(OpenJournal("x", world.origin, world.target)) }
        runBlocking { world.recover() }
        world.journals.entries shouldBe emptyMap()
    }

    @Test
    fun `an unfinished journal part goes, a committed journal that can't be read stays`() {
        val world = World()
        world.raw.putFile(world.t, "${JOURNAL_PART_PREFIX}aa", "{".encodeToByteArray())
        world.raw.putFile(world.t, "${JOURNAL_PREFIX}bb", "{".encodeToByteArray())
        runBlocking { world.journals.put(OpenJournal("aa", world.origin, world.target)) }
        runBlocking { world.journals.put(OpenJournal("bb", world.origin, world.target)) }
        runBlocking { world.recover() }
        world.raw.names(world.t) shouldBe listOf("${JOURNAL_PREFIX}bb")
        world.journals.entries.keys shouldBe setOf("bb")
    }

    @Test
    fun `a journal part whose commit was lost after moves ran is settled like a journal`() {
        val world = World()
        // Stop after a few files moved
        world.raw.crashAt = 14
        try {
            runBlocking { world.move() }
        } catch (_: Crash) {
        }
        world.raw.crashAt = Int.MAX_VALUE
        // The commit rename didn't survive the power cut
        val journal = world.raw.names(world.t).single { it.startsWith(JOURNAL_PREFIX) }
        world.raw.dir(world.t)!!.children.let {
            it[journal.replace(JOURNAL_PREFIX, JOURNAL_PART_PREFIX)] = it.remove(journal)!!
        }
        runBlocking { world.recover() }
        world.verify("part settled")
    }

    @Test
    fun `a journal found without its index entry is settled, its rows only where none exist`() {
        val world = World()
        world.raw.crashAt = 8
        try {
            runBlocking { world.move() }
        } catch (_: Crash) {
        }
        world.raw.crashAt = Int.MAX_VALUE
        world.journals.entries.clear()
        runBlocking { world.recover() }
        world.verify("index lost")
        world.rows.lastRestored shouldBe true
    }

    @Test
    fun `names an open journal holds aren't planned`() {
        val world = World(crossVolume = true).apply { raw.deleteFails = { it.startsWith(IN_FLIGHT_PREFIX) } }
        runBlocking { world.move() }
        world.journals.entries.size shouldBe 1
        // The same originals asked for again: still held by the open journal
        world.downloads.forEachIndexed { i, d ->
            world.raw.putFile(world.o, d.original, "again $i".encodeToByteArray())
        }
        val again = runBlocking { world.move() }
        again shouldBe world.files.map { null }
    }

    @Test
    fun `collision keys ignore case and an archive's extension`() {
        collisionKey("Ch 1.CBZ") shouldBe collisionKey("ch 1")
        isDedupedName("Ch 1 (1).cbz", "Ch 1.cbz") shouldBe true
        isDedupedName("Ch 1 (1)", "Ch 1") shouldBe true
        isDedupedName("Ch 1 (1)", "Ch 1.cbz") shouldBe false
        isDedupedName("Ch 10", "Ch 1") shouldBe false
    }

    @Test
    fun `a merge whose name is taken goes as a row`() {
        val world = World()
        world.raw.putFile(world.t, "CHAPTER 3.cbz", "theirs".encodeToByteArray())
        val files = listOf(
            MoveFile(
                "Ch 3.cbz",
                "Chapter 3.cbz",
                null,
                MoveFile("Ch 3.cbz", "Ch 3 row.cbz", MovedRow("r3", "Old", HiddenRow("Ch 3"))),
            ),
        )
        val outcomes = runBlocking {
            world.engine().move(
                Place(world.origin, world.o),
                Place(world.target, world.t),
                files,
                false,
                emptyList(),
                SeriesRef(1, "series"),
            )
        }
        outcomes shouldBe listOf(Outcome.PLACED)
        world.contentOf(world.t, "Ch 3 row.cbz") shouldBe mapOf("" to "Ch 3.cbz-2")
        world.rows.added["r3"] shouldBe 1
    }

    /**
     * Same-name merges (files and a folder) and rows, stopped half way through and recovered, as a user's force-stop
     * mid-run and relaunch leaves them; returns the world and which downloads had been placed.
     */
    private fun stoppedHalfWay(keep: Boolean, crossVolume: Boolean = false): Pair<World, Set<Int>> {
        val downloads = (1..6).map { Download("Ch $it.cbz", "Ch $it.cbz", row = false, folder = false) } +
            Download("Ch 7", "Ch 7", row = false, folder = true) +
            (8..10).map { Download("Old $it.cbz", "Ch $it r.cbz", row = true, folder = false) }
        val total = World(keep = keep, crossVolume = crossVolume, downloads = downloads)
            .also { runBlocking { it.move() } }.raw.ops
        val world = World(keep = keep, crossVolume = crossVolume, downloads = downloads)
        world.raw.crashAt = total / 2
        try {
            runBlocking { world.move() }
        } catch (_: Crash) {
        }
        world.raw.crashAt = Int.MAX_VALUE
        runBlocking { world.recover() }
        world.verify("stopped half way")
        val placed = downloads.indices.filterTo(HashSet()) { world.contentOf(world.t, downloads[it].final) != null }
        withClue("some placed, some not: $placed") { (placed.size in 1 until downloads.size) shouldBe true }
        return world to placed
    }

    /**
     * The files of a second run as the migration plans it after a first one placed [placed]: a merge whose chapter has
     * a download now comes as a row that may be that download, a row may be its earlier row's file.
     */
    private fun World.rerun(placed: Set<Int>, only: (Int) -> Boolean = { true }) =
        downloads.indices.filter(only).map { i ->
            val d = downloads[i]
            val row = MovedRow(if (i in placed) "u$i again" else "u$i", "Old", HiddenRow(d.original))
            when {
                i !in placed -> MoveFile(d.original, d.final, row.takeIf { d.row })
                d.row -> MoveFile(d.original, "again ${d.final}", row, copies = listOf(d.final))
                else -> MoveFile(d.original, "row ${d.final}", row, copies = listOf(d.final))
            }
        }

    @Test
    fun `a Copy run again after a stop copies only what isn't there yet`() {
        val (world, placed) = stoppedHalfWay(keep = true)
        val rowsBefore = world.rows.added.toMap()
        val outcomes = runBlocking {
            world.engine().move(
                Place(world.origin, world.o),
                Place(world.target, world.t),
                world.rerun(placed),
                true,
                emptyList(),
                SeriesRef(1, "series"),
            )
        }
        outcomes shouldBe List(world.downloads.size) { Outcome.PLACED }
        world.verify("after the second run")
        // Each download once in the target, under the name the first run gave it; no second row for any
        world.raw.names(world.t).sorted() shouldBe world.downloads.map { it.final }.sorted()
        world.rows.added.keys.filter { it.endsWith("again") } shouldBe emptyList()
        world.rows.added.filterKeys { it in rowsBefore } shouldBe rowsBefore
        world.downloads.indices.filter { world.downloads[it].row }.forEach { world.rows.added["u$it"] shouldBe 1 }
    }

    @Test
    fun `a Move run again after a stop moves the rest, nothing twice`() {
        listOf(false, true).forEach { crossVolume ->
            val (world, placed) = stoppedHalfWay(keep = false, crossVolume = crossVolume)
            // The old entry's downloads are what is still in its folder
            val left = world.raw.names(world.o).toSet()
            val outcomes = runBlocking {
                world.engine().move(
                    Place(world.origin, world.o),
                    Place(world.target, world.t),
                    world.rerun(placed) { world.downloads[it].original in left },
                    false,
                    emptyList(),
                    SeriesRef(1, "series"),
                )
            }
            withClue("other volume $crossVolume") {
                outcomes shouldBe List(left.size) { Outcome.PLACED }
                world.verify("after the second run")
                world.raw.names(world.o) shouldBe emptyList()
                world.raw.names(world.t).sorted() shouldBe world.downloads.map { it.final }.sorted()
                world.rows.added.keys.filter { it.endsWith("again") } shouldBe emptyList()
            }
        }
    }

    @Test
    fun `a Copy run again after it finished copies nothing`() {
        val world = World(keep = true)
        runBlocking { world.move() }
        val snapshot = world.raw.snapshot()
        val rows = world.rows.added.toMap()
        val outcomes = runBlocking {
            world.engine().move(
                Place(world.origin, world.o),
                Place(world.target, world.t),
                world.rerun(world.downloads.indices.toSet()),
                true,
                emptyList(),
                SeriesRef(1, "series"),
            )
        }
        outcomes shouldBe List(world.downloads.size) { Outcome.PLACED }
        world.raw.snapshot() shouldBe snapshot
        world.rows.added shouldBe rows
    }

    @Test
    fun `a different download under the name a copy would have is never taken for it`() {
        // Same size as the original (10 bytes), other bytes; and one of another size
        listOf("Ch 3.cbz" to "theirs-123", "Ch 3.cbz" to "theirs").forEach { (name, theirs) ->
            val world = World(keep = true, downloads = listOf(Download(name, name, row = false, folder = false)))
            world.contentOf(world.o, name)!!.getValue("").length shouldBe 10
            world.raw.putFile(world.t, name, theirs.encodeToByteArray())
            val files = listOf(
                MoveFile(name, "Ch 3 row.cbz", MovedRow("r3", "Old", HiddenRow("Ch 3")), copies = listOf(name)),
            )
            val outcomes = runBlocking {
                world.engine().move(
                    Place(world.origin, world.o),
                    Place(world.target, world.t),
                    files,
                    true,
                    emptyList(),
                    SeriesRef(1, "series"),
                )
            }
            withClue(theirs) {
                outcomes shouldBe listOf(Outcome.PLACED)
                world.contentOf(world.t, name) shouldBe mapOf("" to theirs)
                world.contentOf(world.t, "Ch 3 row.cbz") shouldBe mapOf("" to "$name-0")
                world.rows.added["r3"] shouldBe 1
            }
        }
    }

    @Test
    fun `a batch lists each folder a fixed number of times, however many downloads it moves`() {
        fun many(n: Int) = (1..n).map { Download("Ch $it.cbz", "Ch $it.cbz", row = false, folder = false) }
        listOf(
            "move" to { n: Int -> World(downloads = many(n)) },
            "copy" to { n: Int -> World(keep = true, downloads = many(n)) },
            "other volume" to { n: Int -> World(crossVolume = true, downloads = many(n)) },
        ).forEach { (kind, make) ->
            val lists = listOf(10, 200).map { n ->
                val world = make(n)
                runBlocking { world.move() } shouldBe List(n) { Outcome.PLACED }
                world.verify("$kind of $n")
                world.raw.lists.getValue(world.t) to world.raw.lists.getValue(world.o)
            }
            withClue(kind) { lists[1] shouldBe lists[0] }
        }
    }

    @Test
    fun `a provider that can't be asked for one name is listed before every rename`() {
        val world =
            World(downloads = (1..20).map { Download("Ch $it.cbz", "Ch $it x.cbz", row = true, folder = false) })
        world.raw.probeNull = true
        runBlocking { world.move() } shouldBe List(20) { Outcome.PLACED }
        world.verify("no probe")
        // Each of the 20 checks its names afresh: a writer outside the app is seen up to the step itself
        (world.raw.lists.getValue(world.t) >= 40) shouldBe true
    }

    @Test
    fun `a name taken behind the batch's back, in another case, is never replaced`() {
        listOf(false, true).forEach { probeNull ->
            val world = World().apply {
                raw.replaceOnRename = true
                raw.probeNull = probeNull
            }
            val engine = world.engine()
            val plan = runBlocking {
                engine.plan(Place(world.origin, world.o), Place(world.target, world.t), world.files, false, emptyList())
            }!!
            val open = runBlocking { engine.start(plan, SeriesRef(1, "series")) }!!
            // Another app writes the first row's final name, in other case, after the batch listed the target
            world.raw.putFile(world.t, "CH 1 ABC.cbz", "foreign".encodeToByteArray())
            runBlocking { engine.run(open) }
            val settled = runBlocking { engine.finish(open) }
            withClue("probe null $probeNull") {
                settled.outcomes[0] shouldBe Outcome.STRAY
                world.contentOf(world.t, "CH 1 ABC.cbz") shouldBe mapOf("" to "foreign")
                world.raw.names(world.t).single { it.startsWith(IN_FLIGHT_PREFIX) }.let { stray ->
                    world.contentOf(world.t, stray) shouldBe world.downloads[0].content(0)
                }
                settled.outcomes.drop(1) shouldBe List(3) { Outcome.PLACED }
            }
        }
    }

    private companion object {
        /** Entries side by side, as [DownloadMoves] runs them. */
        const val AT_ONCE = 4

        /** The first journal id the worlds hand out. */
        val firstId = 1L.toString(16).padStart(16, '0')

        /** Rows (a file and a folder), a same-name merge, a renamed merge. */
        val standard = listOf(
            Download("Ch 1.cbz", "Ch 1 abc.cbz", row = true, folder = false),
            Download("Ch 2", "Ch 2 def", row = true, folder = true),
            Download("Ch 3.cbz", "Ch 3.cbz", row = false, folder = false),
            Download("Ch 4", "Chapter 4", row = false, folder = true),
        )
    }

    @Test
    fun `a migration stopped at any step is ended once, by the move or by the recovery`() {
        val end = MigrationEnd(current = 1, target = 2, replace = true, favoriteAt = 5)
        val dry = World().apply { migration = end }
        val total = runBlocking { dry.move() }.let { dry.raw.ops }
        dry.ends.made shouldBe listOf(Triple(dry.downloads.size, 0, false))
        for (n in 0..total) {
            val world = World().apply { migration = end }
            world.raw.crashAt = n
            val stopped = try {
                runBlocking { world.move() }
                false
            } catch (_: Crash) {
                true
            }
            world.raw.crashAt = Int.MAX_VALUE
            val before = world.ends.made.size
            runBlocking { world.recover() }
            runBlocking { world.recover() }
            withClue("crash at op $n of $total") {
                world.ends.made.size shouldBe 1
                val (placed, failed, recovered) = world.ends.made.single()
                placed + failed shouldBe world.downloads.size
                // What was placed is what the disk shows; the rest stays with the old entry
                placed shouldBe world.downloads.count { world.contentOf(world.t, it.final) != null }
                // Stopped before the move made it: the recovery did, and says so
                recovered shouldBe (stopped && before == 0)
                world.journals.entries.keys shouldBe emptySet()
            }
        }
    }

    @Test
    fun `a migration whose journal can't be committed is ended once, whatever the index can't do then`() {
        for (fails in listOf("remove", "put", "all")) {
            val world = World().apply {
                migration =
                    MigrationEnd(current = 1, target = 2, replace = true, favoriteAt = 5)
            }
            if (fails == "all") world.journals.failPut = true
            world.raw.beforeOp = { op, _, _, _ ->
                if (op == "rename") {
                    world.journals.failPut = fails == "put"
                    world.journals.failRemove = fails == "remove"
                    throw IOException("storage gone")
                }
            }
            withClue("$fails fails") {
                runBlocking { world.move() }
                world.raw.beforeOp = { _, _, _, _ -> }
                world.journals.failPut = false
                world.journals.failRemove = false
                runBlocking { world.recover() }
                // Only where nothing could be written the recovery makes it
                world.ends.made shouldBe listOf(Triple(0, world.downloads.size, fails == "put"))
                world.journals.entries.keys shouldBe emptySet()
            }
        }
    }

    @Test
    fun `a migration knows why its end couldn't be written`() {
        val run = MigrationRunning()
        val world = World().apply {
            migration = MigrationEnd(current = 1, target = 2, replace = true, favoriteAt = 5, run = run)
            journals.failEnd = IOException("full")
        }
        runBlocking { world.move() }
        run.failure shouldBe world.journals.failEnd
    }

    /** A full Copy of [downloads] already made, as a later Migrate of the same series finds it. */
    private fun copiedBefore(crossVolume: Boolean = false, sameFolder: Boolean = false): World {
        val world = World(keep = true, crossVolume = crossVolume, sameFolder = sameFolder, downloads = copyThenMove)
        runBlocking { world.move() }
        return world
    }

    /** The Migrate after [copiedBefore]: each download's earlier copy is where its first run put it. */
    private fun World.migrateAgain() = runBlocking {
        engine().move(
            Place(origin, o),
            Place(target, t),
            downloads.mapIndexed { i, d ->
                val row = MovedRow("u$i again", "Old", HiddenRow(d.original))
                MoveFile(d.original, "again ${d.final}", row, copies = listOf(d.final))
            },
            false,
            emptyList(),
            SeriesRef(1, "series"),
        )
    }

    private val copyThenMove = listOf(
        Download("Ch 1.cbz", "Ch 1.cbz", row = false, folder = false),
        Download("Ch 2", "Ch 2", row = false, folder = true),
        Download("Old 3.cbz", "Ch 3 r.cbz", row = true, folder = false),
    )

    @Test
    fun `a Migrate after a Copy removes the originals its copies match, through the journal`() {
        listOf(false, true).forEach { crossVolume ->
            val world = copiedBefore(crossVolume)
            val target = world.raw.snapshot().filterKeys { it.startsWith(world.t) }
            val rows = world.rows.added.toMap()
            val outcomes = world.migrateAgain()
            withClue("other volume $crossVolume") {
                outcomes shouldBe List(world.downloads.size) { Outcome.PLACED }
                world.raw.names(world.o) shouldBe emptyList()
                world.raw.snapshot().filterKeys { it.startsWith(world.t) } shouldBe target
                world.rows.added shouldBe rows
                world.journals.entries.keys shouldBe emptySet()
            }
        }
    }

    @Test
    fun `a Migrate after a Copy stopped at any step never loses the only copy`() {
        listOf(false, true).forEach { crossVolume ->
            val probe = copiedBefore(crossVolume)
            val start = probe.raw.ops
            probe.migrateAgain()
            val ops = probe.raw.ops - start
            for (n in 0..ops) {
                val world = copiedBefore(crossVolume)
                world.raw.crashAt = world.raw.ops + n
                try {
                    world.migrateAgain()
                } catch (_: Crash) {
                }
                world.raw.crashAt = Int.MAX_VALUE
                runBlocking { world.recover() }
                withClue("other volume $crossVolume, crash at op $n of $ops") {
                    world.downloads.forEachIndexed { i, d ->
                        world.contentOf(world.t, d.final) shouldBe d.content(i)
                        world.contentOf(world.o, d.original)?.let { it shouldBe d.content(i) }
                    }
                    (world.raw.names(world.o) + world.raw.names(world.t)).filter { it.startsWith(".neiro-") } shouldBe
                        emptyList()
                    world.journals.entries.keys shouldBe emptySet()
                }
                // A rerun takes what is left
                world.migrateAgain()
                world.raw.names(world.o) shouldBe emptyList()
            }
        }
    }

    @Test
    fun `a Migrate after a Copy into a shared folder removes the matching originals there`() {
        val downloads = listOf(Download("Ch 1.cbz", "Ch 1 copy.cbz", row = true, folder = false))
        val world = World(keep = true, sameFolder = true, downloads = downloads)
        runBlocking { world.move() }
        world.raw.names(world.o).sorted() shouldBe listOf("Ch 1 copy.cbz", "Ch 1.cbz")
        val outcomes = runBlocking {
            world.engine().move(
                Place(world.origin, world.o),
                Place(world.target, world.t),
                listOf(MoveFile("Ch 1.cbz", "Ch 1 again.cbz", null, copies = listOf("Ch 1 copy.cbz"))),
                false,
                emptyList(),
                SeriesRef(1, "series"),
            )
        }
        outcomes shouldBe listOf(Outcome.PLACED)
        world.raw.names(world.o) shouldBe listOf("Ch 1 copy.cbz")
        world.contentOf(world.o, "Ch 1 copy.cbz") shouldBe downloads[0].content(0)
    }

    /** Runs [block] with four threads for the entries. */
    private fun withThreads(block: (CoroutineContext) -> Unit) {
        Executors.newFixedThreadPool(AT_ONCE).asCoroutineDispatcher().use(block)
    }

    /** Eight downloads, files and folders, rows and not. */
    private val eight = (1..8).map {
        Download("Ch $it${if (it % 2 == 0) "" else ".cbz"}", "Row $it", row = it % 3 != 0, folder = it % 2 == 0)
    }

    @Test
    fun `entries in other folders run four at a time, each one's steps in order`() = withThreads { threads ->
        val worlds = listOf(
            "move" to World(downloads = eight, parallel = threads),
            "copy" to World(downloads = eight, crossVolume = true, parallel = threads),
            "keep" to World(downloads = eight, keep = true, parallel = threads),
        )
        worlds.forEach { (mode, world) ->
            val steps = (0 until 8).map { Collections.synchronizedList(ArrayList<String>()) }
            // The first four entries each wait at their first step until all four are there: they run at once
            val together = CyclicBarrier(AT_ONCE)
            world.raw.beforeOp = { op, folder, name, _ ->
                val k = world.entryOf(folder, name)
                if (k != null && (folder == world.o || folder == world.t)) {
                    val create = op.startsWith("create")
                    val first = steps[k].isEmpty()
                    steps[k] += if (create) "copy" else op
                    if (k < AT_ONCE && first) together.await(5, TimeUnit.SECONDS)
                }
            }
            withClue(mode) {
                runBlocking { world.move() } shouldBe List(8) { Outcome.PLACED }
                world.verify(mode)
                val expected = when (mode) {
                    "move" -> listOf("rename", "moveInto", "rename")
                    "copy" -> listOf("rename", "copy", "rename")
                    else -> listOf("copy", "rename")
                }
                steps.forEachIndexed { k, done -> withClue("entry $k") { done.toList() shouldBe expected } }
            }
        }
    }

    /**
     * Holds the first entries at chosen steps ([stops]: entry to the number of its steps done) until all four workers
     * are held, then stops the app there; [check] sees the disk before the recovery.
     */
    private fun stopMidRoute(world: World, stops: Map<Int, Int>, check: World.() -> Unit) {
        val done = IntArray(world.downloads.size)
        val held = CyclicBarrier(AT_ONCE)
        world.raw.beforeOp = { op, folder, name, newName ->
            val k = world.entryOf(folder, name) ?: newName?.let { world.entryOf(folder, it) }
            if (k != null && (folder == world.o || folder == world.t) && op != "delete") {
                if (stops[k] == done[k]) {
                    held.await(5, TimeUnit.SECONDS)
                    // The process dies: every call from now on, by any entry, throws
                    synchronized(world.raw) { world.raw.crashAt = 0 }
                    throw Crash()
                }
                done[k]++
            }
        }
        try {
            runBlocking { world.move() }
            error("the move wasn't stopped")
        } catch (_: Crash) {
        }
        world.raw.beforeOp = { _, _, _, _ -> }
        world.raw.crashAt = Int.MAX_VALUE
        world.check()
        runBlocking { world.recover() }
        world.verify("after the recovery")
        val snapshot = world.raw.snapshot()
        runBlocking { world.recover() }
        withClue("a second recovery changes nothing") { world.raw.snapshot() shouldBe snapshot }
    }

    @Test
    fun `a force stop with several entries part way between folders loses nothing`() = withThreads { threads ->
        // 0 not started, 1 hidden in the origin, 2 in the target under its hidden name, 3 done, 4 (3's worker) held
        val stops = mapOf(0 to 0, 1 to 1, 2 to 2, 4 to 0)
        val h = { k: Int -> inFlightName(firstId, k) }
        stopMidRoute(World(downloads = eight, parallel = threads), stops) {
            raw.names(o) shouldContainAll listOf(downloads[0].original, h(1), downloads[4].original)
            raw.names(t) shouldContainAll listOf(h(2), downloads[3].final)
        }
        // Copying: 1 hidden in the origin, 2 copied but not named, 3 named with its hidden original still there
        stopMidRoute(World(downloads = eight, crossVolume = true, parallel = threads), stops) {
            raw.names(o) shouldContainAll listOf(downloads[0].original, h(1), h(2), h(3), downloads[4].original)
            raw.names(t) shouldContainAll listOf(h(2), downloads[3].final)
        }
        // Copy: 1 copied, not named; 2 named; 3 named
        stopMidRoute(World(downloads = eight, keep = true, parallel = threads), mapOf(0 to 0, 1 to 1, 4 to 0, 5 to 0)) {
            raw.names(t) shouldContainAll listOf(h(1), downloads[2].final, downloads[3].final)
        }
    }

    @Test
    fun `a provider's deduped name on one of the entries running together is undone, or found after a stop`() =
        withThreads { threads ->
            // Undone at once: entry 2 goes back to its hidden name. Moving, the settle names it; copying, the copy goes
            // and the whole original stays (C2), as one entry at a time
            listOf(false, true).forEach { crossVolume ->
                val world = World(downloads = eight, crossVolume = crossVolume, parallel = threads)
                world.raw.landAsVariant += world.downloads[2].final
                val second = if (crossVolume) Outcome.ORIGIN else Outcome.PLACED
                runBlocking { world.move() } shouldBe List(8) { if (it == 2) second else Outcome.PLACED }
                world.verify("deduped, crossVolume $crossVolume")
            }
            // Stopped before the undo, while the other entries are held part way: the recovery takes it back
            val world = World(downloads = eight, parallel = threads)
            world.raw.landAsVariant += world.downloads[2].final
            // Entry 2's steps: hide, move, name (lands deduped), then the undo, where it stops
            stopMidRoute(world, mapOf(0 to 0, 1 to 1, 2 to 3, 4 to 0)) {
                raw.names(t) shouldContain "Row 3 (1)"
            }
            world.contentOf(world.t, world.downloads[2].final) shouldBe world.downloads[2].content(2)
        }

    @Test
    fun `entries running together stopped at any step end with every download whole once`() = withThreads { threads ->
        crashEverywhere { World(downloads = eight, parallel = threads) }
        crashEverywhere { World(downloads = eight, crossVolume = true, parallel = threads) }
        crashEverywhere { World(downloads = eight, keep = true, parallel = threads) }
        crashEverywhere(recoveries = 2, configure = { raw.landAsVariant += downloads.map { it.final } }) {
            World(downloads = eight, parallel = threads)
        }
    }
}
