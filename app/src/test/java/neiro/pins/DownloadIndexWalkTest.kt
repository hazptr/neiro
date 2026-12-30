package neiro.pins

import eu.kanade.tachiyomi.data.backup.models.BackupManga
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import neiro.downloads.Crash
import neiro.downloads.FakeStorage
import neiro.downloads.KeptChapterBackup
import neiro.downloads.validNames
import neiro.downloads.withoutCbz
import neiro.library.SeriesKey
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import tachiyomi.domain.chapter.model.Chapter
import kotlin.random.Random
import kotlin.time.Duration.Companion.seconds

/**
 * Random runs of all that touches download files, by the app and by hand, with the app killed and the storage gone at
 * any point: a file the app has made is known as its chapter's for good, none is shown for a chapter it isn't, and a
 * delete takes what it was asked to and nothing else.
 *
 * `-Pneiro.proof=1 -Pneiro.runs=20000 -Pneiro.first=1` runs more, `-Pneiro.seed=5` one.
 */
@ExtendWith(PinnedApp.Phone::class)
class DownloadIndexWalkTest {

    @Test
    fun `every file stays its chapter's`() {
        val one = System.getProperty("neiro.seed")?.toLong()
        val first = System.getProperty("neiro.first")?.toLong() ?: 1
        val seeds = one?.let(::listOf) ?: List(System.getProperty("neiro.runs")?.toInt() ?: RUNS) { first + it }
        val done = sortedMapOf<String, Int>()
        val wrong = seeds.mapNotNull { seed ->
            val walk = Walk(seed)
            val failure = runCatching { pinned { walk.run(this) } }.exceptionOrNull()
            walk.done.forEach { done.merge(it.substringBefore(' '), 1, Int::plus) }
            if (seed % 500 == 0L) println("seed $seed")
            failure?.let { e ->
                val at = e.stackTrace.filter { it.className.startsWith("neiro.") }.take(8).joinToString("\n    ")
                "seed $seed: ${walk.done.joinToString("\n  ", "\n  ")}\n${e.message ?: e}\n    $at"
            }
        }
        println("${seeds.size - wrong.size} of ${seeds.size} right, steps $done")
        wrong.take(8).forEach(::println)
        withClue(wrong.firstOrNull().orEmpty().take(6000)) { wrong.size shouldBe 0 }
    }

    /** A chapter as a source lists it. */
    private data class Listed(val url: String, val name: String, val number: Int, val group: String?)

    /** Whose a file is: of the series [series] the chapter at [url], called [as] last. */
    private data class Truth(val series: Long, val url: String, val last: Listed?)

    private class Walk(seed: Long) {
        private val random = Random(seed)
        val done = ArrayList<String>()
        private lateinit var app: PinnedApp
        private val lists = HashMap<Long, List<Listed>>()

        /** The files by content: those of the app, and those put or renamed by hand, whose names say what they say. */
        private val truths = HashMap<String, Truth>()
        private var contents = 0

        /** The app was killed or the storage gone since the last quiet step. */
        private var isRough = false

        /** The files this step may take away. */
        private var may = emptySet<String>()

        private val all = listOf(OLD, NEW, 3L)

        suspend fun run(app: PinnedApp) {
            this.app = app
            app.source(OLD_SOURCE, "Northwind")
            app.source(NEW_SOURCE, "Moonrise")
            app.series(OLD, OLD_SOURCE)
            app.series(NEW, OLD_SOURCE, title = if (random.nextInt(3) == 0) "Ember Peak" else "Lantern Bay")
            app.series(3, NEW_SOURCE)
            app.now.library.enableChapterNameHash.set(random.nextInt(8) == 0)
            all.forEach { id ->
                lists[id] = List(random.nextInt(2, 6)) { new() }
                refresh(id)
            }
            if (random.nextBoolean()) repeat(random.nextInt(4)) { put() }
            app.now.index.rebuild()
            check()
            repeat(STEPS) {
                step()
                check()
            }
        }

        private fun new() = Listed(
            "/c${contents++}",
            listOf("Chapter 1", "Chapter 2", "Chapter 3", "Extra").random(random),
            random.nextInt(1, 4),
            listOf(null, null, "Harbour").random(random),
        )

        private suspend fun refresh(id: Long) = app.now.refresh(
            id,
            lists.getValue(id).mapIndexed { i, it ->
                Chapter.create().copy(
                    mangaId = id,
                    url = it.url,
                    name = it.name,
                    number = "${it.number}",
                    scanlators = listOfNotNull(it.group),
                    sourceOrder = i.toLong(),
                )
            },
        )

        private suspend fun folder(id: Long): String = app.now.run {
            val manga = manga(id)
            val source = app.sites.getValue(manga.source)
            "/${provider.getSourceDirName(source)}/${provider.getMangaDirName(manga.title)}"
        }

        private class OnDisk(val folder: String, val name: String, val content: String)

        /** The finished downloads there are. */
        private fun files(): List<OnDisk> = app.storage.names("").flatMap { source ->
            app.storage.names("/$source").flatMap { series ->
                val folder = "/$source/$series"
                app.storage.dir(folder)!!.children.filterKeys { !it.startsWith('.') && !it.endsWith("_tmp") }
                    .map { (name, entry) ->
                        val page = if (entry is FakeStorage.Entry.Dir) entry.children["001.jpg"] else entry
                        // A folder whose delete was cut short has none
                        val content =
                            (page as? FakeStorage.Entry.File)?.data?.decodeToString() ?: "half of $folder/$name"
                        OnDisk(folder, name, content)
                    }
            }
        }

        private suspend fun step() {
            val stored = files()
            val before = stored.map { it.content }.toSet()
            isRough = false
            may = emptySet()
            var must = emptySet<String>()
            val id = all.random(random)
            val mode = random.nextInt(10)
            // Quiet, killed at a change of the storage, or the storage gone from one on
            if (mode == 0) app.storage.crashAt = app.storage.ops + random.nextInt(6)
            if (mode == 1) app.storage.isAway = true
            val how = listOf("killed ", "away ").getOrElse(mode) { "" }
            try {
                withTimeout(20.seconds) {
                    when (random.nextInt(14)) {
                        0, 1, 2 -> {
                            val chapter = app.now.chaptersOf(id).filter { it.id !in app.now.downloaded(id) }
                                .filter { row -> lists.getValue(id).any { it.url == row.url } }.randomOrNull(random)
                            log("${how}download $id ${chapter?.url} ${chapter?.name}")
                            if (chapter != null) download(id, chapter, isAway = mode == 1)
                        }

                        3, 4, 5 -> {
                            change(id)
                            log("${how}refresh $id ${lists[id]}")
                            refresh(id)
                        }

                        6 -> {
                            val rows = app.now.chaptersOf(id).filter { it.id in app.now.downloaded(id) }
                                .shuffled(random).take(random.nextInt(1, 4))
                            log("${how}delete $id ${rows.map { it.url }}")
                            val urls = rows.map { it.url }
                            may = truths.filterValues { it.series == id && it.url in urls }.keys
                            // One in a folder that couldn't be renamed with the series isn't shown any more
                            val folder = folder(id)
                            must = stored.filter { it.folder == folder && it.content in may }.map { it.content }.toSet()
                            if (rows.isNotEmpty()) app.now.deleteFromSeries(id, *rows.map { it.id }.toLongArray())
                        }

                        7 -> if (random.nextInt(3) == 0) {
                            log("${how}delete all $id")
                            val folder = folder(id)
                            must = truths.filterValues { it.series == id }.keys intersect
                                files().filter { it.folder == folder }.map { it.content }.toSet()
                            may =
                                must +
                                files().filter { it.folder == folder && it.content !in truths }.map { it.content }
                            app.now.deleteAllFromSeries(id)
                        } else {
                            val file = files().randomOrNull(random)
                            log("${how}Manage deletes ${file?.folder} ${file?.name}")
                            if (file != null) {
                                must = setOf(file.content)
                                may = must
                                manage(file)
                            }
                        }

                        8 -> {
                            val title = listOf("Ember Peak", "Lantern Bay", "Tideway").random(random)
                            log("${how}rename $id to $title")
                            val manga = app.now.manga(id)
                            app.data.exec("UPDATE manga SET remote_title = ? WHERE id = ?", title, id)
                            app.now.downloads.renameManga(manga, title)
                        }

                        9 -> {
                            val to = (all - id).random(random)
                            log("${how}migrate $id to $to")
                            migrate(id, to)
                        }

                        10 -> {
                            log("${how}restart")
                            app.restart()
                        }

                        11 -> {
                            app.now.library.enableChapterNameHash.set(random.nextBoolean())
                            log("${how}hashes ${app.now.library.enableChapterNameHash.get()}")
                        }

                        12 -> {
                            log("${how}by hand")
                            if (mode != 1) byHand()
                        }

                        else -> {
                            log("${how}backup")
                            backup(stored)
                        }
                    }
                }
            } catch (e: Crash) {
                log("died")
            } catch (e: TimeoutCancellationException) {
                throw IllegalStateException("It doesn't end", e)
            }
            if (mode == 0) {
                isRough = app.storage.ops > app.storage.crashAt
                app.restart()
            }
            if (mode == 1) {
                isRough = true
                app.storage.isAway = false
            }
            app.now.downloads.queueState.value.takeIf { it.isNotEmpty() }
                ?.let { app.now.downloads.cancelQueuedDownloads(it) }
            app.data.exec("UPDATE manga SET user_favorite_at = 1000")
            if (random.nextInt(6) == 0) {
                // One can't be listed for a while: nothing is known less, and nothing else
                val folder = (all.map { folder(it) } + "" + "/Northwind (EN)").random(random)
                log("  $folder can't be listed")
                app.storage.failList[folder] = 100
                app.now.index.rebuild()
                app.storage.failList.clear()
            }
            app.now.index.rebuild()
            val now = files().map { it.content }.toSet()
            withClue("Gone") { (before - now - may).filterNot { it.startsWith("half") } shouldBe emptyList() }
            if (!isRough) withClue("Still there") { (must intersect now) shouldBe emptySet() }
            (truths.keys - now).forEach { truths.remove(it) }
        }

        private fun log(step: String) {
            done += step
        }

        private suspend fun download(id: Long, chapter: Chapter, isAway: Boolean) {
            val content = "of ${contents++}"
            truths[content] = Truth(id, chapter.url, listed(id, chapter.url))
            try {
                app.now.download(chapter.id, page = content.toByteArray())
            } catch (e: Exception) {
                if (!isAway) throw e
            }
        }

        private fun listed(id: Long, url: String) = lists.getValue(id).firstOrNull { it.url == url }

        /** The source has other chapters, names or urls. */
        private fun change(id: Long) {
            val list = lists.getValue(id).toMutableList()
            repeat(random.nextInt(1, 4)) {
                val at = list.indices.randomOrNull(random) ?: return@repeat
                when (random.nextInt(6)) {
                    0, 1 -> list += new()
                    2 -> if (list.size > 1) list.removeAt(at)
                    3 -> list[at] = list[at].copy(name = new().name)
                    4 -> list[at] = list[at].copy(url = "/c${contents++}")
                    5 -> list[at] = list[at].copy(group = new().group)
                }
            }
            lists[id] = list
        }

        private suspend fun manage(file: OnDisk) {
            app.now.explorer.scan()
            val series = app.now.explorer.load(emptySet())
                .singleOrNull { "/${it.ref.source}/${it.ref.series}" == file.folder } ?: return
            val picked = series.chapters.filter { it.file.withoutCbz == file.name.withoutCbz }
            if (picked.isEmpty()) return
            app.now.explorer.delete(listOf(neiro.explorer.ExplorerSelection(series, picked)))
        }

        private suspend fun migrate(from: Long, to: Long) {
            app.now.migrate(from, to)
        }

        private suspend fun byHand() {
            val file = files().randomOrNull(random)
            when (random.nextInt(if (file == null) 1 else 3)) {
                0 -> put()

                1 -> {
                    log("  gone ${file!!.folder} ${file.name}")
                    app.storage.dir(file.folder)!!.children.remove(file.name)
                    may = setOf(file.content)
                    truths.remove(file.content)
                }

                2 -> {
                    val children = app.storage.dir(file!!.folder)!!.children
                    val name = aName(file.folder)
                    if (children.keys.any { it.withoutCbz.equals(name.withoutCbz, ignoreCase = true) }) return
                    log("  ${file.folder} ${file.name} now $name")
                    children[name] = children.remove(file.name)!!
                    truths.remove(file.content)
                }
            }
        }

        /** Puts a file into a series' folder under a name a chapter's could have. */
        private suspend fun put() {
            val folder = folder(all.random(random))
            val name = aName(folder)
            if (app.storage.names(folder).any { it.withoutCbz.equals(name.withoutCbz, ignoreCase = true) }) return
            log("  put $folder $name")
            app.storage.putFolder(folder, name, mapOf("001.jpg" to "of ${contents++}".toByteArray()))
        }

        private suspend fun aName(folder: String): String {
            val rows = all.filter { folder(it) == folder }.flatMap { app.now.chaptersOf(it) }
            val names = rows.flatMap { app.now.provider.validNames(it) }.filterNot { it.endsWith(".cbz") }
            return (names + "Notes").random(random)
        }

        /** The table is lost, and what a backup said of it comes back. */
        private suspend fun backup(stored: List<OnDisk>) {
            val written = all.map { id -> app.now.manga(id).let { BackupManga(source = it.source, url = it.url) } }
            KeptChapterBackup.fill(all.map { app.now.manga(it) }, written)
            app.data.exec("DELETE FROM neiro_download")
            // A folder that couldn't be renamed with its series is nobody's in a backup
            stored.forEach { file ->
                if (truths[file.content]?.let { folder(it.series) != file.folder } == true) truths.remove(file.content)
            }
            app.restart()
            KeptChapterBackup.restoring(written).restore()
        }

        suspend fun check() = withClue(done.takeLast(3).joinToString("\n")) {
            val now = app.now
            val shown = all.associateWith { id -> now.downloaded(id) }
            val rows = all.associateWith { id -> now.chaptersOf(id) }
            val keys = all.associateBy { SeriesKey.of(now.manga(it)) }
            val stored = files()
            val found = all.associateWith { HashSet<Long>() }
            stored.forEach { file ->
                val (source, series) = file.folder.drop(1).split('/')
                val folder = neiro.downloads.DownloadIndex.folderKey(source, series)
                val entry = now.provider.neiroIndex.folder(folder)[file.name]
                val told = entry?.chapter?.let {
                    Truth(keys.getValue(SeriesKey(it.source, it.series)), it.chapter, null)
                }
                val truth = truths[file.content]
                val row = told?.let { rows.getValue(it.series).firstOrNull { row -> row.url == it.url } }
                withClue("$file ${file.folder} ${file.name}: is $truth, said to be $told") {
                    when {
                        truth == null && told != null && row != null -> {
                            // By its name, from now on it is known
                            truths[file.content] = Truth(told.series, told.url, listed(told.series, told.url))
                        }

                        truth != null && !isSame(truth, told, row) -> error("Another's")

                        truth != null -> truths[file.content] =
                            Truth(told!!.series, told.url, listed(told.series, told.url) ?: truth.last)
                    }
                }
                if (row != null && file.folder == folder(told.series)) found.getValue(told.series) += row.id
            }
            withClue("Shown as downloaded") { shown shouldBe found }
        }

        /** Whether the chapter [told] is the one of [truth]: as it was, or as what a refresh or a migration made of it. */
        private fun isSame(truth: Truth, told: Truth?, row: Chapter?): Boolean {
            if (told == null) return false
            if (told.series == truth.series && told.url == truth.url) return true
            if (told.url.substringBefore('#') == truth.url.substringBefore('#')) return true
            // Its source has dropped it, and another it lists is the same
            val last = truth.last ?: return row != null
            if (told.series == truth.series && listed(truth.series, truth.url) != null) return false
            val now = listed(told.series, told.url) ?: return false
            return now.name == last.name && now.number == last.number && now.group == last.group
        }
    }

    private companion object {
        const val RUNS = 20
        const val STEPS = 12
    }
}
