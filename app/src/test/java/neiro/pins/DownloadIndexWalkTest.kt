package neiro.pins

import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mihon.core.common.MangaOrdinal
import neiro.chapters.chapterNumber
import neiro.details.Edit
import neiro.details.sourceTitle
import neiro.downloads.Crash
import neiro.downloads.FakeStorage
import neiro.downloads.KeptChapterBackup
import neiro.downloads.validNames
import neiro.downloads.withoutCbz
import neiro.explorer.ExplorerChapter
import neiro.explorer.ExplorerModel
import neiro.explorer.ExplorerSelection
import neiro.library.SeriesKey
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.extension.ExtendWith
import tachiyomi.domain.chapter.model.Chapter
import kotlin.random.Random
import kotlin.time.Duration.Companion.seconds

/**
 * Random runs of all that touches download files, by the app and by hand, with the app killed and the storage gone at
 * any point: a file the app has made is known as its chapter's for good, none is shown for a chapter it isn't, and a
 * delete takes what it was asked to and nothing else. No chapter loses its read mark or gets one of another number.
 *
 * `-Pneiro.proof=1 -Pneiro.runs=20000 -Pneiro.first=1` runs more, `-Pneiro.seed=5` one.
 */
@ExtendWith(PinnedApp.Phone::class)
class DownloadIndexWalkTest {

    @Test
    @Timeout(900)
    fun `every file stays its chapter's`() {
        val one = System.getProperty("neiro.seed")?.toLong()
        val first = System.getProperty("neiro.first")?.toLong() ?: 1
        val seeds = one?.let(::listOf) ?: List(System.getProperty("neiro.runs")?.toInt() ?: RUNS) { first + it }
        val done = sortedMapOf<String, Int>()
        val wrong = seeds.mapNotNull { seed ->
            val walk = Walk(seed)
            val failure = runCatching {
                PinnedApp(if (seed % 5 == 0L) "file" else "content").use { app -> runBlocking { walk.run(app) } }
            }.exceptionOrNull()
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

        /** In half of the runs the user gives the series titles of his own, which nothing here may notice. */
        private val titles = Random(seed + 1_000_000).takeIf { seed % 2 == 0L }
        val done = ArrayList<String>()
        private lateinit var app: PinnedApp
        private val lists = HashMap<Long, List<Listed>>()

        /** The files by content: those of the app, and those put or renamed by hand, whose names say what they say. */
        private val truths = HashMap<String, Truth>()
        private var contents = 0

        /** The app was killed or the storage gone since the last quiet step. */
        private var isRough = false

        /**
         * The series each file whose chapter isn't known had a name of when it was first looked at, or again as none of them
         * had that folder any more: one that gets such a chapter later has no claim on a file that was there.
         */
        private val fitted = HashMap<String, MutableSet<Long>>()

        /** Those that had nobody's name when first looked at: they may stay nobody's when a chapter gets theirs. */
        private val nobodys = HashSet<String>()

        /** The files this step must leave in their folders. */
        private var staying = emptyMap<String, String>()

        /** The files this step may take away. */
        private var may = emptySet<String>()

        /** The series one step may have moved the files of, onto the other. */
        private var moving: Pair<Long, Long>? = null

        /** The files that had a chapter in a list: it stays there with them, whatever the source lists. */
        private val shownOnce = HashSet<String>()

        /** The numbers read in each series so far. */
        private val read = HashMap<Long, MutableSet<Double>>()

        /** The rows that were read at the last check, with their urls: an id comes again. */
        private var marked = emptySet<Pair<Long, String>>()

        /** The series this step may bring marks to from another. */
        private var markedByMove: Long? = null

        private val library = listOf(OLD, NEW, 3L)

        /** The last isn't in the library. */
        private val all = library + 4L

        suspend fun run(app: PinnedApp) {
            this.app = app
            app.source(OLD_SOURCE, "Northwind")
            app.source(NEW_SOURCE, "Moonrise")
            app.series(OLD, OLD_SOURCE)
            app.series(NEW, OLD_SOURCE, title = if (random.nextInt(3) == 0) "Ember Peak" else "Lantern Bay")
            app.series(3, NEW_SOURCE)
            app.series(4, OLD_SOURCE)
            ownLibrary()
            app.now.library.enableChapterNameHash.set(random.nextInt(8) == 0)
            all.forEach { id ->
                lists[id] = List(random.nextInt(2, 6)) { new(id) }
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

        private suspend fun ownLibrary() =
            app.data.exec("UPDATE manga SET user_favorite_at = CASE id WHEN 4 THEN NULL ELSE 1000 END")

        /** The urls the series had: another chapter gets one that another series has, or a new one. */
        private val used = HashMap<Long, HashSet<String>>()

        private fun url(id: Long): String {
            val own = used.getOrPut(id, ::HashSet)
            val others = if (random.nextInt(3) == 0) (used - id).values.flatten().filter { it !in own } else emptyList()
            return (others.randomOrNull(random) ?: "/c${contents++}").also { own += it }
        }

        private fun new(id: Long) = Listed(
            url(id),
            listOf("Chapter 1", "Chapter 2", "Chapter 3", "Extra").random(random),
            random.nextInt(1, 4),
            listOf(null, null, "Harbour").random(random),
        )

        /** The series whose last refresh was cut short: a file may have its new address before the list has it. */
        private val behind = HashSet<Long>()

        private suspend fun refresh(id: Long) {
            behind += id
            app.now.refresh(id, rows(id))
            behind -= id
        }

        private fun rows(id: Long) = lists.getValue(id).mapIndexed { i, it ->
            Chapter.create().copy(
                mangaId = id,
                url = it.url,
                name = it.name,
                number = MangaOrdinal.parse("${it.number}"),
                scanlators = listOfNotNull(it.group),
                sourceOrder = i.toLong(),
            )
        }

        private suspend fun folder(id: Long): String = app.now.run {
            val manga = manga(id)
            val source = app.sites.getValue(manga.source)
            "/${provider.getSourceDirName(source)}/${provider.getMangaDirName(manga.sourceTitle)}"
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

        /** Gives a series a title, also that of another or of its folder, or takes it away. */
        private suspend fun retitle(random: Random) {
            val id = all.random(random)
            val title = listOf("Ember Peak", "Lantern Bay", "Tideway", "Mine: 2", null).random(random)
            log("  edit $id to $title")
            app.data.edits.change(id) { it.copy(title = title?.let(::Edit)) }
        }

        private suspend fun step() {
            titles?.let { if (it.nextInt(3) > 0) retitle(it) }
            val stored = files()
            val before = stored.map { it.content }.toSet()
            isRough = false
            may = emptySet()
            staying = emptyMap()
            moving = null
            markedByMove = null
            var must = emptySet<String>()
            val id = all.random(random)
            val mode = random.nextInt(10)
            if (random.nextInt(8) == 0) {
                log("  the cache is empty")
                app.storage.failList[""] = 1000
                app.restart(clearsCache = true)
                app.now.index.awaitIndex()
                app.storage.failList.clear()
            }
            if (random.nextInt(4) == 0) {
                val row = app.now.chaptersOf(id).random(random)
                log("  read $id ${row.url}")
                app.data.exec("UPDATE chapter SET user_read = 1 WHERE id = ?", row.id)
                read.getOrPut(id, ::HashSet) += row.chapterNumber
            }
            if (random.nextInt(12) == 0) readsAsEmpty(id)
            // Quiet, killed before or after a change of the storage, or the storage gone from one on
            if (mode == 0) app.storage.crashAt = app.storage.ops + random.nextInt(6)
            if (mode == 0) app.storage.diesAfter = random.nextBoolean()
            if (mode == 1) app.storage.isAway = true
            val how = listOf("killed ", "away ").getOrElse(mode) { "" }
            try {
                withTimeout(20.seconds) {
                    when (random.nextInt(19)) {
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
                            val shown = app.now.downloaded(id)
                            val owned = truths.values.filter { it.series == id }.map { it.url }
                            val rows = app.now.chaptersOf(id).filter { it.id in shown || it.url in owned }
                                .shuffled(random).take(random.nextInt(1, 4))
                            log("${how}delete $id ${rows.map { it.url }}")
                            val urls = rows.map { it.url }
                            may = truths.filterValues { it.series == id && it.url in urls }.keys
                            // One in a folder that couldn't be renamed with the series isn't shown any more
                            val folder = folder(id)
                            must = stored.filter { it.folder == folder && it.content in may }.map { it.content }.toSet()
                            if (rows.isNotEmpty()) app.now.deleteFromSeries(id, *rows.map { it.id }.toLongArray())
                        }

                        7 -> {
                            log("${how}delete all $id")
                            val folder = folder(id)
                            must = truths.filterValues { it.series == id }.keys intersect
                                files().filter { it.folder == folder }.map { it.content }.toSet()
                            may = must + files().filter { it.folder == folder && isOnlyOf(id, it) }.map { it.content }
                            app.now.deleteAllFromSeries(id)
                        }

                        16, 17, 18 -> {
                            must = files().randomOrNull(random)?.let { manage(it, how) }.orEmpty()
                        }

                        8 -> {
                            val title = listOf("Ember Peak", "Lantern Bay", "Tideway").random(random)
                            log("${how}rename $id to $title")
                            val manga = app.now.manga(id)
                            val folder = folder(id)
                            // What another there may have doesn't come along
                            staying = files().filter { file ->
                                file.folder == folder && file.content !in truths && !isOnlyOf(id, file)
                            }.associate { it.content to folder }
                            app.now.files.beforeRenaming(manga, title)
                            app.data.exec("UPDATE manga SET remote_title = ? WHERE id = ?", title, id)
                            app.now.downloads.renameManga(manga, title)
                        }

                        9 -> {
                            val from = library.random(random)
                            val to = (library - from).random(random)
                            log("${how}migrate $from to $to")
                            moving = from to to
                            markedByMove = to
                            app.now.migrate(from, to)
                        }

                        10 -> {
                            log("${how}restart")
                            app.restart()
                        }

                        11 -> {
                            app.now.library.enableChapterNameHash.set(random.nextBoolean())
                            log("${how}hashes ${app.now.library.enableChapterNameHash.get()}")
                        }

                        12, 13 -> {
                            log("${how}by hand")
                            if (mode != 1) byHand()
                        }

                        14 -> {
                            val from = library.random(random)
                            val to = listOf(OLD_SOURCE, NEW_SOURCE).random(random)
                            log("${how}source migrator: $from to $to")
                            app.now.sourceMigrates(listOf(from), to, "/m${contents++}")
                        }

                        15 -> {
                            log("${how}answer")
                            answer(isQuiet = mode > 1)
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
            ownLibrary()
            if (random.nextInt(6) == 0) {
                // One can't be listed for a while: nothing is known less, and nothing else
                val folder = (all.map { folder(it) } + "" + "/Northwind (EN)").random(random)
                log("  $folder can't be listed")
                app.storage.failList[folder] = 100
                app.now.index.rebuild()
                app.storage.failList.clear()
            }
            app.now.index.rebuild()
            val left = files()
            val now = left.map { it.content }.toSet()
            withClue("Taken along") {
                left.filter { staying.getOrDefault(it.content, it.folder) != it.folder }.map { it.name } shouldBe
                    emptyList()
            }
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
                when (random.nextInt(7)) {
                    0, 1 -> list += new(id)

                    2 -> if (list.size > 1) list.removeAt(at)

                    3 -> list[at] = list[at].copy(name = new(id).name)

                    4 -> list[at] = list[at].copy(url = url(id))

                    5 -> list[at] = list[at].copy(group = new(id).group)

                    6 -> list[at].name.let { name ->
                        if (list.any { it.name != name }) list.removeAll { it.name == name }
                    }
                }
            }
            lists[id] = list
        }

        /**
         * The series in [folder] that the file [content], whose chapter isn't known, had a name of; one only looked at doesn't
         * count where a library series fits.
         */
        private suspend fun mayBe(content: String, folder: String) = fitted[content].orEmpty()
            .filter { folder(it) == folder }.let { ids -> ids.filter(library::contains).ifEmpty { ids } }

        /** Whether [file], whose chapter isn't known, can be no other series' there than [id]; with no name to go by, any's. */
        private suspend fun isOnlyOf(id: Long, file: OnDisk) = file.content !in truths &&
            mayBe(file.content, file.folder).ifEmpty { all.filter { folder(it) == file.folder } }.all { it == id }

        /** Deletes or moves [file], or all of its row, in Manage downloads; what must be gone then. */
        private suspend fun manage(file: OnDisk, how: String): Set<String> {
            app.now.explorer.scan()
            val hidden = if (random.nextInt(4) == 0) setOf(all.random(random)) else emptySet()
            val rows = app.now.explorer.load(hidden).filter { "/${it.ref.source}/${it.ref.series}" == file.folder }

            // An archive beside a folder is one with it
            fun of(chapters: List<ExplorerChapter>) = files().filter { one ->
                one.folder == file.folder && chapters.any { it.file.withoutCbz == one.name.withoutCbz }
            }

            // What a series left behind when it went from the folder can't be told from the others' any more
            suspend fun mayBe(content: String) = mayBe(content, file.folder)
            withClue("Hidden $hidden") {
                rows.flatMap { of(it.chapters) }.filter { one ->
                    val of = truths[one.content]
                    if (of != null) of.series in hidden else mayBe(one.content).any(hidden::contains)
                }.map { it.name } shouldBe emptyList()
            }
            // It lists what the cache has
            val series = rows.singleOrNull { of(it.chapters).any { one -> one.content == file.content } }
                ?: return emptySet()
            val picked = series.chapters.filter { it.file.withoutCbz == file.name.withoutCbz }
            val isWhole = random.nextInt(3) > 0
            val selection = ExplorerSelection(series, picked.takeUnless { isWhole })
            val owner = series.manga?.id
            withClue("In the row of $owner: ${of(selection.items).map { it.name to truths[it.content] }}") {
                of(selection.items).all {
                    truths[it.content]?.series.let { of -> of == null || owner == null || of == owner }
                } shouldBe
                    true
            }
            // The row is as it was then
            val isStale = random.nextInt(4) == 0
            if (isStale) {
                val id = all.random(random)
                change(id)
                log("  refresh $id ${lists[id]}")
                refresh(id)
                app.now.index.rebuild()
                check()
            }
            val here = all.filter { folder(it) == file.folder }
            val asked = of(selection.items).map { it.content }.toSet()
            val (going, others) = asked.partition { content ->
                val of = truths[content]?.series
                when {
                    owner == null -> if (of != null) of !in here else content in nobodys || mayBe(content).isEmpty()
                    of != null -> of == owner
                    else -> !isWhole || mayBe(content).all { it == owner }
                }
            }
            staying = others.associateWith { file.folder }
            if (random.nextInt(3) > 0) {
                log("${how}Manage deletes ${file.folder} $owner ${selection.items.map { it.file }}, whole: $isWhole")
                may = going.toSet()
                app.now.explorer.delete(listOf(selection))
                // In a folder of several what is nobody's for sure may stay
                return may.filterTo(HashSet()) {
                    if (owner == null) truths[it] != null || mayBe(it).isEmpty() else !isWhole || truths[it] != null
                }
                    .takeUnless { isStale }.orEmpty()
            }
            val target = (library - setOfNotNull(owner)).random(random)
            log(
                "${how}Manage moves ${file.folder} $owner ${selection.items.map {
                    it.file
                }} to $target, whole: $isWhole",
            )
            moving = owner?.let { it to target }
            // Of two files of a chapter one goes by its name there
            val twice = going.mapNotNull { truths[it] }.groupBy { it.series to it.url }.filterValues { it.size > 1 }
            going.filter { content -> owner == null || truths[content]?.let { it.series to it.url } in twice }
                .forEach { truths.remove(it) }
            markedByMove = target
            app.now.explorer.moveTo(listOf(selection), app.now.manga(target))
            return emptySet()
        }

        /** The downloads folder reads as empty for a while, in which the source has other chapters and [id] migrates. */
        private suspend fun readsAsEmpty(id: Long) {
            val folder = folder(id)
            val has = files().any { it.folder == folder && truths[it.content]?.series == id }
            val root = app.storage.dir("")!!.children
            val away = root.toMap()
            root.clear()
            app.now.index.rebuild()
            change(id)
            log("  reads as empty: refresh $id ${lists[id]}")
            refresh(id)
            if (id in library && random.nextBoolean()) {
                val to = (library - id).random(random)
                log("  and migrate $id to $to")
                moving = id to to
                markedByMove = to
                app.now.migrate(id, to)
                if (has) withClue("Left behind") { app.now.manga(id).favorite shouldBe true }
                ownLibrary()
            }
            root.clear()
            root += away
            app.now.index.rebuild()
            check()
            moving = null
            markedByMove = null
        }

        private suspend fun byHand() {
            val file = files().randomOrNull(random)
            when (random.nextInt(if (file == null) 1 else 4)) {
                0 -> put()

                1 -> {
                    log("  gone ${file!!.folder} ${file.name}")
                    app.storage.dir(file.folder)!!.children.remove(file.name)
                    may = setOf(file.content)
                    truths.remove(file.content)
                }

                2 -> {
                    val children = app.storage.dir(file!!.folder)!!.children
                    val name = aName(file.folder) + if (file.name.endsWith(".cbz")) ".cbz" else ""
                    if (children.keys.any { it.withoutCbz.equals(name.withoutCbz, ignoreCase = true) }) return
                    log("  ${file.folder} ${file.name} now $name")
                    children[name] = children.remove(file.name)!!
                    truths.remove(file.content)
                    fitted.remove(file.content)
                    nobodys.remove(file.content)
                }

                3 -> {
                    // Its archive, in its place or beside it
                    val name = "${file!!.name}.cbz"
                    val children = app.storage.dir(file.folder)!!.children
                    if (file.name.endsWith(".cbz") || name in children) return
                    val isBeside = random.nextBoolean()
                    val content = if (isBeside) "of ${contents++}" else file.content
                    log("  archive ${file.folder} $name, beside: $isBeside")
                    if (!isBeside) children.remove(file.name)
                    app.storage.putFile(file.folder, name, content.toByteArray())
                    truths[file.content]?.let { truths[content] = it }
                }
            }
        }

        /**
         * Says of an unclear file whose it is, that it stays so, or that it is to be asked about again; when [isQuiet] also
         * after the chapters asked about have changed.
         */
        private suspend fun answer(isQuiet: Boolean) {
            app.now.explorer.scan()
            val unclear = ExplorerModel.unclear(app.now.explorer.load(emptySet()))
            val (series, file) = unclear.randomOrNull(random) ?: return
            val choice = app.now.explorer.choices(series, file, emptySet()).filter {
                !it.isDownloaded
            }.randomOrNull(random)
            if (choice == null || random.nextInt(3) == 0) {
                log("  ${file.file} is left")
                app.now.explorer.leave(series, file)
                if (random.nextBoolean()) app.now.explorer.askAgain(series, file)
                return
            }
            val id = choice.manga.id
            if (isQuiet) {
                when (random.nextInt(4)) {
                    0 -> {
                        change(id)
                        log("  refresh $id ${lists[id]}")
                        refresh(id)
                    }

                    1 -> {
                        log("  download $id ${choice.chapter.url}")
                        download(id, choice.chapter, isAway = false)
                    }
                }
                app.now.index.rebuild()
                check()
            }
            val row = app.now.chaptersOf(id).find { it.id == choice.chapter.id && it.url == choice.chapter.url }
            val isFree = row != null && row.id !in app.now.downloaded(id)
            log("  ${file.file} is $id ${choice.chapter.url}, free: $isFree")
            if (!app.now.explorer.give(series, file, choice)) return
            withClue("The answer was for a chapter that isn't there, or has a file") { isFree shouldBe true }
            files().filter { "/${series.ref.source}/${series.ref.series}" == it.folder }
                .filter { it.name.withoutCbz == file.file.withoutCbz }.forEach {
                    truths[it.content] = Truth(id, choice.chapter.url, listed(id, choice.chapter.url))
                }
            // A second tap on the same row
            val next = unclear.find { it.first.ref == series.ref && it.second.file != file.file } ?: return
            withClue("Two files by one answer") {
                app.now.explorer.give(next.first, next.second, choice) shouldBe false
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
            return if (random.nextInt(4) == 0) "Notes" else (names + "Notes").random(random)
        }

        /**
         * The table is lost, and what a backup said of it comes back, in chunks: a series that isn't there yet has another
         * title, and there may be a look between two.
         */
        private suspend fun backup(stored: List<OnDisk>) {
            val written = library.map { app.backedUp(app.now.manga(it)) }
            KeptChapterBackup.fill(library.map { app.now.manga(it) }, written)
            app.data.exec("DELETE FROM neiro_download")
            // Nobody's in a backup: what is in a folder that couldn't be renamed with its series, or of one not in it
            stored.forEach { file ->
                val truth = truths[file.content]
                if (truth != null &&
                    (truth.series == 4L || folder(truth.series) != file.folder)
                ) {
                    truths.remove(file.content)
                }
            }
            app.restart(clearsCache = true)
            val titles = library.associateWith { app.now.manga(it).sourceTitle }
            suspend fun called(id: Long, title: String) =
                app.data.exec("UPDATE manga SET remote_title = ? WHERE id = ?", title, id)
            library.forEach { called(it, "Not there yet $it") }
            library.zip(written).shuffled(random).chunked(random.nextInt(1, 4)).forEach { chunk ->
                log("  restores ${chunk.map { it.first }}")
                val restore = KeptChapterBackup.restoring(chunk.map { it.second })
                chunk.forEach { (id, _) -> called(id, titles.getValue(id)) }
                if (random.nextInt(4) == 0) app.now.index.rebuild()
                restore.restore()
                if (random.nextBoolean()) app.now.index.rebuild()
            }
        }

        suspend fun check() = withClue(done.takeLast(3).joinToString("\n")) {
            val now = app.now
            val shown = all.associateWith { id -> now.downloaded(id) }
            val rows = all.associateWith { id -> now.chaptersOf(id) }
            checkMarks(rows)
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

                        truth != null && row == null && told?.url == truth.url && file.content in shownOnce &&
                            file.folder == folder(truth.series) && truth.series !in behind -> error("No chapter")

                        truth != null -> truths[file.content] =
                            Truth(told!!.series, told.url, listed(told.series, told.url) ?: truth.last)
                    }
                }
                if (row != null) shownOnce += file.content
                if (truths[file.content] == null && fitted[file.content].orEmpty().none { folder(it) == file.folder }) {
                    val isNew = file.content !in fitted
                    fitted.getOrPut(file.content, ::HashSet) += all.filter { id ->
                        folder(id) == file.folder &&
                            rows.getValue(id).any { file.name.withoutCbz in names(it) }
                    }
                    if (isNew && fitted.getValue(file.content).isEmpty()) nobodys += file.content
                }
                if (row != null && file.folder == folder(told.series)) found.getValue(told.series) += row.id
            }
            withClue("Shown as downloaded") { shown shouldBe found }
        }

        private val named = HashMap<Triple<String, String, List<String>>, Set<String>>()

        /** What a file of [chapter] may be called. */
        private fun names(chapter: Chapter): Set<String> =
            named.getOrPut(Triple(chapter.url, chapter.name, chapter.scanlators)) {
                app.now.provider.validNames(chapter).mapTo(HashSet()) { it.withoutCbz }
            }

        private fun checkMarks(rows: Map<Long, List<Chapter>>) {
            rows.forEach { (id, chapters) ->
                val numbers = read.getOrPut(id, ::HashSet)
                val (isRead, isUnread) = chapters.partition { it.read }
                if (id == markedByMove) numbers += isRead.map { it.chapterNumber }
                withClue("Marked read in $id") {
                    isRead.filter { it.chapterNumber !in numbers }.map { it.url } shouldBe emptyList()
                }
                withClue("No longer read in $id") {
                    isUnread.filter { it.id to it.url in marked }.map { it.url } shouldBe emptyList()
                }
            }
            marked = rows.values.flatten().filter { it.read }.mapTo(HashSet()) { it.id to it.url }
        }

        /** Whether the chapter [told] is the one of [truth]: as it was, or as what a refresh or a migration made of it. */
        private fun isSame(truth: Truth, told: Truth?, row: Chapter?): Boolean {
            if (told == null) return false
            if (told.series != truth.series && truth.series to told.series != moving) return false
            if (told.series == truth.series && told.url == truth.url) return true
            if (told.url.substringBefore('#') == truth.url.substringBefore('#')) return true
            // Its source has dropped it, and another it lists is the same
            val last = truth.last ?: return row != null
            if (told.series == truth.series && listed(truth.series, truth.url) != null) return false
            // One it dropped waits in the list while the downloads aren't listed, and a migration finds it there
            val now = listed(told.series, told.url)
                ?: row?.takeIf { told.series != truth.series }
                    ?.let { Listed(it.url, it.name, it.chapterNumber.toInt(), it.scanlator) }
                ?: return false
            return now.name == last.name && now.number == last.number && now.group == last.group
        }
    }

    private companion object {
        const val RUNS = 20
        const val STEPS = 12
    }
}
