package neiro.pins

import eu.kanade.tachiyomi.data.download.model.Download
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import neiro.downloads.HiddenRow
import neiro.downloads.KeptRow
import neiro.downloads.Listing
import neiro.downloads.ownFileName
import neiro.downloads.withoutCbz
import neiro.explorer.ExplorerSelection
import neiro.explorer.ExplorerSeries
import neiro.library.SeriesKey
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import tachiyomi.domain.history.model.HistoryUpdate
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.CountDownLatch
import kotlin.time.Instant

/**
 * A delete's files, index, records, rows and queue: from the series, and from Manage downloads, whose delete is one of
 * its own.
 */
@ExtendWith(PinnedApp.Phone::class)
class DeleteDownloadsTest {

    private val one = "Chapter 1"
    private val two = "Chapter 2"
    private val three = "Chapter 3.cbz"

    /** Three chapters with downloads, without any that aren't on the source. */
    private suspend fun PinnedApp.prepare() {
        source(OLD_SOURCE, "Northwind")
        series(OLD, OLD_SOURCE)
        (1..3).forEach { chapter(10L + it, OLD, it) }
        downloaded(OLD_FOLDER, one, two, three)
    }

    /** Chapter 14 isn't on the source any more, called as chapter 12 is; its download has the name only it can have. */
    @IgnorableReturnValue
    private suspend fun PinnedApp.keep(record: KeptRow = KeptRow()): String {
        val chapter = chapter(14, OLD, 2)
        val file = now.provider.ownFileName(chapter, cbz = false)
        downloaded(OLD_FOLDER, file)
        records(chapter.url to record)
        now.history.upsertHistory(HistoryUpdate(chapter.id, Instant.fromEpochMilliseconds(1), 1))
        return file
    }

    private suspend fun PinnedApp.records(vararg records: Pair<String, KeptRow>) {
        val _ = now.kept.update(SeriesKey.of(now.manga(OLD))) { it + records }
    }

    /** What is there after either delete of the chapters [ids], whose files are [names]; without any of all. */
    private fun both(
        ids: List<Long>,
        names: List<String>,
        before: suspend PinnedApp.() -> Unit = {},
        after: suspend PinnedApp.(isSeries: Boolean) -> Unit,
    ) = listOf(true, false).forEach { isSeries ->
        pinned {
            prepare()
            before()
            when {
                !isSeries -> now.deleteInManage(*names.toTypedArray())
                ids.isEmpty() -> now.deleteAllFromSeries(OLD)
                else -> now.deleteFromSeries(OLD, *ids.toLongArray())
            }
            withClue(if (isSeries) "From the series" else "In Manage downloads") { after(isSeries) }
        }
    }

    @Test
    fun `one goes with its file and index entry, its row stays`() = both(listOf(13), listOf(three)) {
        downloads() shouldBe Downloads(listOf(one, two), setOf(one, two), listOf(11, 12, 13))
    }

    @Test
    fun `the last ones take the folders with them`() = both(listOf(11, 12, 13), listOf(one, two, three)) {
        downloads() shouldBe Downloads(emptyList(), null, listOf(11, 12, 13))
        storage.names("") shouldBe emptyList()
    }

    @Test
    fun `a downloaded series leaves nothing once its chapters are deleted one by one`() = pinned {
        source(OLD_SOURCE, "Northwind")
        series(OLD, OLD_SOURCE, title = "What? A \"story\".")
        chapter(11, OLD, 1) { copy(name = "Ch:1/ What?") }
        chapter(12, OLD, 2) { copy(name = "Глава 2...", scanlators = listOf("A/B ", "C")) }
        now.download(11, 12)
        val folder = "/Northwind (EN)/What_ A _story_"
        storage.names("/Northwind (EN)") shouldBe listOf(folder.substringAfterLast('/'))
        storage.names(folder).toSet() shouldBe setOf("Ch_1_ What_", "A_B , C_Глава 2")
        now.deleteFromSeries(OLD, 11)
        storage.names(folder).size shouldBe 1
        now.deleteFromSeries(OLD, 12)
        storage.names("") shouldBe emptyList()
    }

    @Test
    fun `all go, and the source's folder stays while another series is in it`() = both(
        emptyList(),
        emptyList(),
        before = { val _ = storage.mkdirs("/Northwind (EN)/Lantern") },
    ) {
        downloads() shouldBe Downloads(emptyList(), null, listOf(11, 12, 13))
        storage.names("/Northwind (EN)") shouldBe listOf("Lantern")
    }

    @Test
    fun `a file no chapter has goes with all, and stays when the chapters go one by one`() {
        val stray = "Something else"
        both(emptyList(), emptyList(), before = { downloaded(OLD_FOLDER, stray) }) {
            storage.names("") shouldBe emptyList()
        }
        both(listOf(11, 12, 13), listOf(one, two, three), before = { downloaded(OLD_FOLDER, stray) }) {
            downloads() shouldBe Downloads(listOf(stray), setOf(stray), listOf(11, 12, 13))
        }
    }

    // Not on the source

    @Test
    fun `one not on the source goes with its row, record and history, the one of the same name stays`() {
        lateinit var file: String
        both(
            listOf(14),
            listOf("Chapter 2_${hashOf("/c14")}"),
            before = { file = keep() },
        ) {
            file shouldBe "Chapter 2_${hashOf("/c14")}"
            downloads() shouldBe Downloads(listOf(one, two, three), setOf(one, two, "Chapter 3"), listOf(11, 12, 13))
            data.column("SELECT chapter_id FROM history") shouldBe emptyList()
        }
    }

    @Test
    fun `the one of the same name on the source goes alone`() {
        lateinit var file: String
        both(listOf(12), listOf(two), before = { file = keep() }) {
            downloads() shouldBe
                Downloads(
                    listOf(one, three, file).sorted(),
                    setOf(one, "Chapter 3", file),
                    listOf(11, 12, 13, 14),
                    setOf("/c14"),
                )
            now.downloaded(OLD) shouldBe setOf(11L, 13L, 14L)
        }
    }

    @Test
    fun `all go with the rows not on the source, the hidden ones' records too`() = both(
        emptyList(),
        emptyList(),
        before = {
            keep()
            records("/hidden" to KeptRow(hidden = HiddenRow("Chapter 7")))
        },
    ) {
        downloads() shouldBe Downloads(emptyList(), null, listOf(11, 12, 13))
    }

    @Test
    fun `one after the other the hidden ones' records stay, though the folder goes`() = both(
        listOf(11, 12, 13),
        listOf(one, two, three),
        before = { records("/hidden" to KeptRow(hidden = HiddenRow("Chapter 7"))) },
    ) {
        downloads() shouldBe Downloads(emptyList(), null, listOf(11, 12, 13), setOf("/hidden"))
    }

    // Same names

    @Test
    fun `a file that two on the source may have goes with neither, but where it is picked itself`() = both(
        listOf(15),
        listOf(two),
        before = {
            chapter(15, OLD, 2)
            now.downloaded(OLD) shouldBe setOf(11L, 13L)
        },
    ) { isSeries ->
        val left = if (isSeries) listOf(one, two, three) else listOf(one, three)
        downloads() shouldBe Downloads(left, left.toSet() - three + "Chapter 3", listOf(11, 12, 13, 15))
        now.downloaded(OLD) shouldBe setOf(11L, 13L)
    }

    // The queue

    @Test
    fun `a queued one leaves the queue, the others stay in it`() = both(
        listOf(12, 13),
        listOf(two, three),
        before = {
            chapter(16, OLD, 6)
            now.queue(12, 13, 16)
        },
    ) {
        downloads() shouldBe Downloads(listOf(one), setOf(one), listOf(11, 12, 13, 16), queue = listOf(16))
    }

    @Test
    fun `all empties the series' queue and takes the folder, with what was downloaded of a chapter so far`() = both(
        emptyList(),
        emptyList(),
        before = {
            series(NEW, OLD_SOURCE, title = "Lantern Bay")
            chapter(16, OLD, 6)
            chapter(26, NEW, 6)
            now.queue(16, 26)
            downloaded(OLD_FOLDER, "Chapter 6_tmp")
        },
    ) {
        downloads() shouldBe Downloads(emptyList(), null, listOf(11, 12, 13, 16), queue = listOf(26))
        storage.names("/Northwind (EN)") shouldBe emptyList()
        // For the other series' one
        storage.names("") shouldBe listOf("Northwind (EN)")
    }

    @Test
    fun `an empty folder stays while the queue is to download into it`() = both(
        listOf(11, 12, 13),
        listOf(one, two, three),
        before = {
            chapter(16, OLD, 6)
            now.queue(16)
        },
    ) {
        storage.names("/Northwind (EN)") shouldBe listOf("Ember Peak")
        now.downloaded(OLD) shouldBe emptySet()
    }

    // What the settings hold back

    @Test
    fun `a bookmarked one stays when deleted from the series but not with all, and goes in Manage downloads`() {
        val bookmark: suspend PinnedApp.() -> Unit = {
            data.exec("UPDATE chapter SET user_bookmark = 1 WHERE id = 12")
        }
        both(listOf(11, 12), listOf(one, two), before = bookmark) { isSeries ->
            storage.names(OLD_FOLDER) shouldBe if (isSeries) listOf(two, three) else listOf(three)
        }
        both(emptyList(), emptyList(), before = bookmark) { storage.names("") shouldBe emptyList() }
    }

    @Test
    fun `read ones of a category that is left out stay when deleted from the series, and go in Manage downloads`() =
        both(
            listOf(11, 12),
            listOf(one, two),
            before = {
                data.category(5)
                now.mangas.setMangaCategories(OLD, listOf(5))
                now.downloading.removeExcludeCategories.set(setOf("5"))
                data.exec("UPDATE chapter SET user_read = 1 WHERE id = 12")
            },
        ) { isSeries ->
            storage.names(OLD_FOLDER) shouldBe if (isSeries) listOf(two, three) else listOf(three)
        }

    @Test
    fun `one not on the source goes though it is bookmarked`() = both(
        listOf(14),
        listOf("Chapter 2_${hashOf("/c14")}"),
        before = {
            keep()
            data.exec("UPDATE chapter SET user_bookmark = 1 WHERE id = 14")
        },
    ) {
        downloads().rows shouldBe listOf(11, 12, 13)
    }

    // A storage that fails

    @Test
    fun `a file that can't be deleted stays, and is still shown as downloaded`() = listOf(two, three).forEach { stuck ->
        both(listOf(11, 12, 13), listOf(one, two, three), before = { storage.deleteFails = { it == stuck } }) {
            downloads() shouldBe Downloads(listOf(stuck), setOf(stuck.withoutCbz), listOf(11, 12, 13))
            now.index.rebuild()
            downloads().index shouldBe setOf(stuck.withoutCbz)
        }
    }

    @Test
    fun `a file that can't be deleted is still shown as downloaded when its folder can't be listed`() = both(
        listOf(11, 12),
        listOf(one, two),
        before = {
            now.index.awaitIndex()
            storage.deleteFails = {
                storage.failList[OLD_FOLDER] = 100
                it == two
            }
        },
    ) {
        storage.failList.clear()
        downloads() shouldBe Downloads(listOf(two, three), setOf(two, "Chapter 3"), listOf(11, 12, 13))
    }

    @Test
    fun `one not on the source whose file can't be deleted stays with all it has`() {
        lateinit var file: String
        both(
            listOf(14),
            listOf("Chapter 2_${hashOf("/c14")}"),
            before = {
                file = keep()
                storage.deleteFails = { it == file }
            },
        ) {
            downloads() shouldBe Downloads(
                listOf(one, two, three, file).sorted(),
                setOf(one, two, "Chapter 3", file),
                listOf(11, 12, 13, 14),
                setOf("/c14"),
            )
            data.column("SELECT chapter_id FROM history") shouldBe listOf("14")
        }
    }

    @Test
    fun `all of a folder that can't be deleted, what is left is still shown as downloaded`() {
        lateinit var file: String
        both(
            emptyList(),
            emptyList(),
            before = {
                file = keep()
                storage.deleteFails = { it == file || it == two }
            },
        ) { isSeries ->
            // One storage call takes what it can, in the folder's order, until the first that fails
            val left = if (isSeries) listOf(two, three, file) else listOf(two, file)
            downloads() shouldBe Downloads(
                left.sorted(),
                left.map { it.withoutCbz }.toSet(),
                listOf(11, 12, 13, 14),
                setOf("/c14"),
            )
        }
    }

    @Test
    fun `while the storage can't be read, one not on the source keeps its row and its file`() = pinned {
        prepare()
        val file = keep()
        now.index.awaitIndex()
        storage.failList[OLD_FOLDER] = 100
        now.deleteFromSeries(OLD, 14)
        storage.failList.clear()
        downloads().files shouldBe listOf(one, two, three, file).sorted()
        downloads().rows shouldBe listOf(11, 12, 13, 14)
        downloads().records shouldBe setOf("/c14")
    }

    /** After its last chapter's file is gone, or before anything is, [folder] can't be listed any more. */
    private fun unlisted(folder: String, isFirst: Boolean = false, delete: suspend PinnedApp.() -> Unit) = pinned {
        prepare()
        series(NEW, OLD_SOURCE, title = "Lantern Bay")
        downloaded("/Northwind (EN)/Lantern Bay", one)
        now.index.awaitIndex()
        if (isFirst) {
            storage.failList[folder] = 100
        } else {
            storage.deleteFails = {
                storage.failList[folder] = 100
                false
            }
        }
        delete()
        storage.failList.clear()
        storage.names("/Northwind (EN)/Lantern Bay") shouldBe listOf(one)
    }

    @Test
    fun `a series folder that can't be listed isn't empty`() {
        unlisted(OLD_FOLDER) {
            now.deleteFromSeries(OLD, 11)
            downloads() shouldBe Downloads(listOf(two, three), setOf(two, "Chapter 3"), listOf(11, 12, 13))
        }
        unlisted(OLD_FOLDER) {
            now.deleteInManage(one)
            storage.names(OLD_FOLDER) shouldBe listOf(two, three)
        }
    }

    @Test
    fun `a source folder that can't be listed isn't empty`() {
        unlisted("/Northwind (EN)") { now.deleteAllFromSeries(OLD) }
        unlisted("/Northwind (EN)") { now.deleteFromSeries(OLD, 11, 12, 13) }
        unlisted("/Northwind (EN)") { now.deleteInManage() }
    }

    @Test
    fun `what is left of a folder that can't be listed is still shown as downloaded`() = unlisted(OLD_FOLDER) {
        storage.deleteFails = {
            storage.failList[OLD_FOLDER] = 100
            it == two
        }
        now.deleteAllFromSeries(OLD)
        downloads().index shouldBe setOf(one, two, "Chapter 3")
    }

    @Test
    fun `while a series folder can't be listed all in it is still shown as downloaded`() =
        listOf(false, true).forEach { hasKept ->
            unlisted(OLD_FOLDER, isFirst = true) {
                if (hasKept) records("/gone" to KeptRow())
                // So many are looked for in a listing
                (21L..80).forEach { chapter(it, OLD, it.toInt()) }
                now.deleteFromSeries(OLD, 11, 12, *(21L..80).toList().toLongArray())
                val there = downloads()
                there.index.orEmpty().intersect(there.files.map { it.withoutCbz }.toSet()) shouldBe
                    there.files.map { it.withoutCbz }.toSet()
                there.files shouldBe listOf(one, two, three)
            }
        }

    @Test
    fun `a folder that is gone though its delete failed isn't shown any more`() = pinned {
        prepare()
        // Or the source's folder goes from the index, and it with that
        val _ = storage.mkdirs("/Northwind (EN)/Lantern")
        now.index.awaitIndex()
        storage.deleteFails = {
            val _ = storage.dir("/Northwind (EN)")!!.children.remove("Ember Peak")
            true
        }
        now.deleteAllFromSeries(OLD)
        downloads().index.orEmpty() shouldBe emptySet()
    }

    @Test
    fun `pages that can't be listed don't go for an archive without them`() = pinned {
        prepare()
        downloaded(OLD_FOLDER, "Chapter 6_tmp")
        storage.failList["$OLD_FOLDER/Chapter 6_tmp"] = 100
        shouldThrow<InvocationTargetException> { now.archive("Chapter 6") }
        // Nor is one begun
        storage.names(OLD_FOLDER) shouldBe listOf(one, two, three, "Chapter 6_tmp")
    }

    @Test
    fun `a delete whose caller goes away half way tells everyone all the same`() = pinned {
        prepare()
        val _ = keep()
        now.index.awaitIndex()
        coroutineScope {
            val caller = launch(start = CoroutineStart.LAZY) { now.deleteFromSeries(OLD, 11, 14) }
            storage.deleteFails = {
                caller.cancel()
                false
            }
            caller.join()
        }
        downloads() shouldBe Downloads(listOf(two, three), setOf(two, "Chapter 3"), listOf(11, 12, 13))
    }

    /** The storage goes away as [at] is deleted, and is back later. */
    private fun goneAt(at: String, delete: suspend PinnedApp.() -> Unit) = pinned {
        prepare()
        val file = keep()
        now.index.awaitIndex()
        storage.deleteFails = {
            storage.isAway = it == at
            storage.isAway
        }
        delete()
        storage.isAway = false
        val files = downloads().files
        withClue("$at: $files") {
            (file in files) shouldBe true
            downloads().rows shouldBe listOf(11, 12, 13, 14)
            downloads().records shouldBe setOf("/c14")
            files.forEach { (it.withoutCbz in downloads().index.orEmpty()) shouldBe true }
            data.column("SELECT chapter_id FROM history") shouldBe listOf("14")
        }
    }

    @Test
    fun `what isn't found as the storage went away during a delete isn't deleted`() {
        val last = "Chapter 2_${hashOf("/c14")}"
        listOf(one, last).forEach { at ->
            goneAt(at) { now.deleteFromSeries(OLD, 11, 14) }
            // It deletes side by side: the kept one could go before the storage does
            goneAt(at) { now.deleteInManage(*listOf(one, last).take(if (at == one) 1 else 2).toTypedArray()) }
        }
        goneAt("Ember Peak") { now.deleteAllFromSeries(OLD) }
        goneAt("Ember Peak") { now.deleteInManage() }
    }

    @Test
    fun `what can't be read from the start is still shown as downloaded`() = listOf(false, true).forEach { isAll ->
        pinned {
            prepare()
            now.index.awaitIndex()
            storage.isAway = true
            if (isAll) now.deleteAllFromSeries(OLD) else now.deleteFromSeries(OLD, 11)
            storage.isAway = false
            downloads() shouldBe Downloads(listOf(one, two, three), setOf(one, two, "Chapter 3"), listOf(11, 12, 13))
        }
    }

    // What is being downloaded

    /** Chapter 16, queued after the three. */
    private suspend fun PinnedApp.prepareQueued() {
        prepare()
        chapter(16, OLD, 6)
        now.index.awaitIndex()
        now.queue(16)
    }

    private suspend fun PinnedApp.inManage(): ExplorerSeries {
        now.explorer.scan() shouldBe true
        return now.explorer.load(emptySet()).single()
    }

    @Test
    fun `all goes with what was downloaded so far, also when a chapter was finished meanwhile`() = pinned {
        prepareQueued()
        val listed = inManage()
        downloaded(OLD_FOLDER, "Chapter 5", "Chapter 6_tmp")
        now.explorer.delete(listOf(ExplorerSelection(listed)))
        storage.names(OLD_FOLDER) shouldBe listOf("Chapter 5")
    }

    @Test
    fun `chapters go with what was downloaded of them so far, not of others`() = pinned {
        prepareQueued()
        downloaded(OLD_FOLDER, "Chapter 6_tmp", "Chapter 6.cbz_tmp", "Chapter 7_tmp")
        now.deleteFromSeries(OLD, 11, 16)
        storage.names(OLD_FOLDER) shouldBe listOf(two, three, "Chapter 7_tmp")
    }

    @Test
    fun `what is being downloaded for another series of the source's title stays`() = pinned {
        source(OLD_SOURCE, "Northwind")
        series(OLD, OLD_SOURCE)
        series(3, OLD_SOURCE)
        chapter(16, OLD, 6)
        chapter(36, 3, 6)
        now.index.awaitIndex()
        now.queue(16, 36)
        downloaded(OLD_FOLDER, "Chapter 5", "Chapter 6_tmp")
        now.deleteFromSeries(OLD, 16)
        now.queued shouldBe listOf(36L)
        storage.names(OLD_FOLDER) shouldBe listOf("Chapter 5", "Chapter 6_tmp")
    }

    @Test
    fun `a delete waits for what is being downloaded to stop`() = pinned {
        prepareQueued()
        val listed = inManage()
        downloaded(OLD_FOLDER, "Chapter 5")
        val begins = CompletableDeferred<Unit>()
        val goesOn = CountDownLatch(1)
        storage.beforeOp = { _, _, name, _ ->
            if (name == "Chapter 6_tmp") {
                begins.complete(Unit)
                goesOn.await()
            }
        }
        now.startDownloads()
        begins.await()
        coroutineScope {
            launch(Dispatchers.IO) { now.explorer.delete(listOf(ExplorerSelection(listed))) }
            val _ = now.downloads.queueState.first { it.isEmpty() }
            goesOn.countDown()
        }
        now.scope.coroutineContext.job.cancelAndJoin()
        storage.names(OLD_FOLDER) shouldBe listOf("Chapter 5")
    }

    @Test
    fun `a delete of others leaves what is being downloaded alone`() = pinned {
        prepareQueued()
        val asked = CompletableDeferred<Unit>()
        coEvery { sites.getValue(OLD_SOURCE).getPageList(any()) } coAnswers {
            // Once only
            asked.complete(Unit) shouldBe true
            awaitCancellation()
        }
        now.startDownloads()
        asked.await()
        now.deleteFromSeries(OLD, 11)
        now.downloads.queueState.value.single().status shouldBe Download.State.QUEUE
        storage.names(OLD_FOLDER) shouldBe listOf(two, three, "Chapter 6_tmp")
        now.queued shouldBe listOf(16L)
    }

    // How often a folder is listed, which takes long on Android

    /** How many listings [act] takes, with 502 chapters downloaded, the last of them not on the source. */
    private fun listings(act: suspend PinnedApp.(ExplorerSeries) -> Unit): Int {
        var listings = 0
        pinned {
            source(OLD_SOURCE, "Northwind")
            series(OLD, OLD_SOURCE)
            // At once, as a source's list comes: each addition reads the chapters there are
            val listed = (1..502).map { newChapter(it.toLong(), OLD, it) }
            now.chapters.updateFromRemote(emptyList(), listed, emptyList()).map { it.id } shouldBe (1L..502L).toList()
            downloaded(OLD_FOLDER, *(1..501).map { "Chapter $it" }.toTypedArray())
            records("/c502" to KeptRow())
            downloaded(OLD_FOLDER, now.provider.ownFileName(now.chapter(502), cbz = false))
            now.index.awaitIndex()
            now.explorer.scan() shouldBe true
            val series = now.explorer.load(emptySet()).single()
            storage.listings = 0
            act(series)
            listings = storage.listings
        }
        return listings
    }

    @Test
    fun `opening a series lists no folder, and a delete of 500 no more than one of a single chapter`() {
        listings { now.downloaded(OLD).size shouldBe 502 } shouldBe 0
        val (one, many) = listOf(1, 500).map { count ->
            listings { now.deleteFromSeries(OLD, *LongArray(count) { it + 1L }) } to
                listings { now.explorer.delete(listOf(ExplorerSelection(it, it.chapters.take(count)))) }
        }
        many shouldBe one
        (listings { now.deleteAllFromSeries(OLD) } < 20) shouldBe true
    }

    // Later

    @Test
    fun `what waits to be deleted is deleted after a restart too, by the names it had`() = pinned {
        prepare()
        now.downloads.enqueueChaptersToDelete(listOf(now.chapter(12)), now.manga(OLD))
        restart()
        now.index.awaitIndex()
        now.downloads.deletePendingChapters()
        downloads() shouldBe Downloads(listOf(one, three), setOf(one, "Chapter 3"), listOf(11, 12, 13))
        (now.files.fs.list(OLD_FOLDER) as Listing.Listed).nodes.size shouldBe 2
    }
}
