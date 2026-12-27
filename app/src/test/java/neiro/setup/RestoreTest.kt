package neiro.setup

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class RestoreTest {

    private fun stage(
        saved: RestoreStage = RestoreStage.RUNNING,
        isStarting: Boolean = false,
        hasWork: Boolean? = true,
        hasBegun: Boolean = false,
        hasWaited: Boolean = false,
    ) = restoreStage(saved, isStarting, hasWork, hasBegun, hasWaited)

    @Test
    fun `it runs from its start on, and again after the app was killed`() {
        RestoreStage.entries.forEach { stage(it, isStarting = true, hasWork = false) shouldBe RestoreStage.RUNNING }
        stage(hasBegun = true) shouldBe RestoreStage.RUNNING
        // Opened again: Android wasn't asked yet, then has the work, then begins it
        stage(hasWork = null) shouldBe RestoreStage.RUNNING
        stage() shouldBe RestoreStage.RUNNING
        stage(hasBegun = true, hasWaited = true) shouldBe RestoreStage.RUNNING
    }

    @Test
    fun `work that is gone or never begins is one that stopped`() {
        stage(hasWork = false) shouldBe RestoreStage.STOPPED
        stage(hasWaited = true) shouldBe RestoreStage.STOPPED
        stage(hasWork = null, hasWaited = true) shouldBe RestoreStage.STOPPED
    }

    @Test
    fun `an end stays until it was seen, whatever the worker still does`() {
        listOf(RestoreStage.RESTORED, RestoreStage.STOPPED, RestoreStage.NONE).forEach {
            stage(it, hasWork = true, hasBegun = true) shouldBe it
            stage(it, hasWork = false, hasWaited = true) shouldBe it
        }
    }

    @Test
    fun `the time left, from a tenth on and while it is more than a minute`() {
        minutesLeft(30.seconds, 0f) shouldBe null
        minutesLeft(1.minutes, 0.09f) shouldBe null
        minutesLeft(1.minutes, 0.1f) shouldBe 9
        minutesLeft(4.minutes, 0.42f) shouldBe 6
        minutesLeft(1.minutes, 0.5f) shouldBe null
        minutesLeft(61.seconds, 0.5f) shouldBe 2
        minutesLeft(10.minutes, 1f) shouldBe null
    }

    @Test
    fun `apps like this one, without itself, extensions and those that only sound like it`() {
        likeApps(
            listOf(
                "eu.kanade.tachiyomi.extension.en.example",
                "eu.kanade.tachiyomi.sy",
                "app.komikku.beta",
                "app.neiro",
                "app.neiro.next",
                "app.mihonster",
                "app.mihon",
                "eu.kanade.tachiyomi",
                "app.anikku",
                "com.android.settings",
            ),
            own = "app.neiro.next",
        ) shouldBe listOf("app.mihon", "app.komikku.beta", "eu.kanade.tachiyomi", "eu.kanade.tachiyomi.sy", "app.neiro")
    }

    /** A folder by its files' paths; a name that ends in a slash is a folder. */
    private fun backups(vararg files: String, modified: Long = 0) = findBackups("", ZoneOffset.UTC) { folder ->
        val here = if (folder.isEmpty()) "" else "$folder/"
        files.filter { it.startsWith(here) }.map { it.removePrefix(here) }.groupBy { it.substringBefore('/') }
            .map { (name, paths) -> FolderFile(here + name, name, modified, isFolder = paths.any { '/' in it }) }
    }

    @Test
    fun `backups in every folder these apps use, newest first by their names`() {
        backups(
            "autobackup/app.mihon_2026-12-26_10-24-33.tachibk",
            "autobackup/app.mihon_2026-12-26_22-24-33.tachibk",
            "app.komikku_2026-12-27_08-00-00.tachibk",
            "backup/tachiyomi_2022-01-02_03-04.proto.gz",
            "backup/automatic/tachiyomi_2023-01-02_03-04.proto.gz",
            "automatic/eu.kanade.tachiyomi.j2k_2024-01-02_03-04.tachibk",
            "downloads/app.mihon_2027-01-01_00-00-00.tachibk",
            "autobackup/notes.txt",
            "backup/old_2021-01-02_03-04.json",
        ) shouldBe listOf(
            FoundBackup(
                "app.komikku_2026-12-27_08-00-00.tachibk",
                LocalDateTime.of(2026, 12, 27, 8, 0),
                "app.komikku",
            ),
            FoundBackup(
                "autobackup/app.mihon_2026-12-26_22-24-33.tachibk",
                LocalDateTime.of(2026, 12, 26, 22, 24, 33),
                "app.mihon",
            ),
            FoundBackup(
                "autobackup/app.mihon_2026-12-26_10-24-33.tachibk",
                LocalDateTime.of(2026, 12, 26, 10, 24, 33),
                "app.mihon",
            ),
            FoundBackup(
                "automatic/eu.kanade.tachiyomi.j2k_2024-01-02_03-04.tachibk",
                LocalDateTime.of(2024, 1, 2, 3, 4),
                "eu.kanade.tachiyomi.j2k",
            ),
            FoundBackup(
                "backup/automatic/tachiyomi_2023-01-02_03-04.proto.gz",
                LocalDateTime.of(2023, 1, 2, 3, 4),
                null,
            ),
            FoundBackup("backup/tachiyomi_2022-01-02_03-04.proto.gz", LocalDateTime.of(2022, 1, 2, 3, 4), null),
        )
    }

    @Test
    fun `a name without a date, or with an impossible one, goes by the file's own`() {
        val made = LocalDateTime.of(2026, 1, 2, 3, 4)
        val modified = made.toInstant(ZoneOffset.UTC).toEpochMilli()
        backups("mine.tachibk", "app.mihon_2026-13-40_10-24-33.tachibk", modified = modified).map { it.made } shouldBe
            listOf(made, made)
    }

    @Test
    fun `ten at the most, and none in a folder without any`() {
        val many = (10..25).map { "app.mihon_2026-12-${it}_10-00-00.tachibk" }.toTypedArray()
        backups(*many).map { it.made.dayOfMonth } shouldBe (25 downTo 16).toList()
        backups("downloads/a.cbz") shouldBe emptyList()
    }

    @Test
    fun `only this app's own folder is where the folder picker opens`() {
        Restore.ownFolderOf("primary:Neiro/autobackup/app.neiro_2026-12-26_10-24-33.tachibk") shouldBe "primary:Neiro"
        Restore.ownFolderOf("primary:Download/app.neiro_2026-12-26_10-24-33.tachibk") shouldBe "primary:Download"
        Restore.ownFolderOf("primary:Mihon/autobackup/app.mihon_2026-12-26_10-24-33.tachibk") shouldBe null
        Restore.ownFolderOf("primary:app.neiro_2026-12-26_10-24-33.tachibk") shouldBe null
    }

    @Test
    fun `a file that can only be read for now is copied, in place of the last one`(@TempDir dir: File) {
        val folder = File(dir, "restore")
        val bytes = ByteArray(100_000) { it.toByte() }
        lastingCopy(folder, isLasting = false) { "old".byteInputStream() }!!.readText() shouldBe "old"
        val copy = lastingCopy(folder, isLasting = false) { bytes.inputStream() }!!
        copy.readBytes().contentEquals(bytes) shouldBe true
        folder.listFiles()!!.toList() shouldBe listOf(copy)
    }

    @Test
    fun `a file that stays readable isn't touched`(@TempDir dir: File) {
        lastingCopy(File(dir, "restore"), isLasting = true) { error("Read") } shouldBe null
        dir.list()!!.toList() shouldBe emptyList()
    }

    @Test
    fun `half a copy goes, and the last one stays`(@TempDir dir: File) {
        val last = lastingCopy(dir, isLasting = false) { "old".byteInputStream() }!!
        shouldThrow<IOException> {
            lastingCopy(dir, isLasting = false) {
                object : InputStream() {
                    private var left = 10_000
                    override fun read(): Int = if (left-- > 0) 1 else throw IOException("Gone")
                }
            }
        }
        dir.listFiles()!!.toList() shouldBe listOf(last)
    }
}
