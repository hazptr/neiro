package neiro.pins

import eu.kanade.domain.chapter.model.applyFilters
import eu.kanade.tachiyomi.util.chapter.getNextUnread
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import mihon.core.common.MangaOrdinal
import neiro.chapters.chapterNumber
import neiro.downloads.KeptRow
import neiro.library.SeriesKey
import neiro.place.numberOrId
import neiro.uploads.ChapterCounts
import neiro.uploads.ChapterListFilter
import neiro.uploads.ChapterUploads
import neiro.uploads.PickUpload
import neiro.uploads.SameChapter
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import tachiyomi.core.common.preference.TriState
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ChapterUpdate
import tachiyomi.domain.chapter.model.ContentAccess
import tachiyomi.domain.chapter.service.getChapterSort
import tachiyomi.domain.history.model.HistoryUpdate
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.asMangaCover
import tachiyomi.domain.updates.model.UpdatesWithRelations
import tachiyomi.source.local.LocalSource
import kotlin.random.Random
import kotlin.time.Instant

/** Which chapters a series shows is said in many places: here for random series with random settings, all agree. */
@ExtendWith(PinnedApp.Phone::class)
class SameListTest {

    private val groups = listOf("Alpha", "Beta", "Gamma", "Delta")

    /** The number [n], every fourth one a letter's, as sources write it: each upload in its own way. */
    private fun written(n: Int, upload: Int): String = when {
        n % 4 == 0 -> if (upload == 1) "$n.1" else "${n}a"
        upload == 1 -> "$n.0"
        else -> "$n"
    }

    private suspend fun PinnedApp.random(id: Long, random: Random) {
        fun oneIn(times: Int) = random.nextInt(times) == 0
        series(id, 1, title = "Series $id")
        val count = random.nextInt(1, 25)
        val readTo = random.nextInt(-3, count)
        val hasCopies = !oneIn(3)
        // In some only those with a letter have copies
        val onlyLetters = id % 5 == 0L
        val rows = (1..count).flatMap { n ->
            List(if (hasCopies && (n % 4 == 0 || !onlyLetters)) random.nextInt(1, 4) else 1) { upload ->
                val isRead = n <= readTo && !oneIn(6)
                Chapter.create().copy(
                    mangaId = id,
                    url = "/$id/$n/$upload",
                    number = if (oneIn(50)) null else MangaOrdinal.parse(written(n, upload)),
                    name = if (oneIn(6)) "Chapter $n special 1" else "Chapter $n",
                    scanlators = groups.shuffled(random).take(listOf(0, 1, 1, 1, 1, 1, 2).random(random)),
                    language = listOf(null, "en", "en", "en", "fr", "es").random(random),
                    volume = MangaOrdinal("${n / 10 + 1}").takeIf { oneIn(5) },
                    sourceOrder = (count - n) * 10L + upload,
                    read = isRead,
                    bookmark = oneIn(12),
                    lastPageRead = if (!isRead && oneIn(8)) 3 else 0,
                    contentAccess = if (oneIn(12)) ContentAccess.Locked else ContentAccess.Open,
                )
            }
        }
        val all = now.chapters.updateFromRemote(emptyList(), rows, emptyList())
        all.filter { it.read && !oneIn(3) }.forEach {
            now.history.upsertHistory(
                HistoryUpdate(it.id, Instant.fromEpochMilliseconds(100_000 - it.sourceOrder), 60_000),
            )
        }
        val manga = now.manga(id)
        if (oneIn(2)) now.uploads.titleMode(manga).set(ChapterUploads.Mode.entries.random(random).name)
        if (oneIn(3)) now.uploads.titleOrder(manga).set(groups.shuffled(random).take(2))
        if (oneIn(3)) now.languages.hidden(manga).set(setOf(listOf("en", "fr", "es").random(random)))
        if (oneIn(4)) now.mangas.setExcludedScanlators(id, setOf((groups + ChapterUploads.UNKNOWN).random(random)))
        if (oneIn(6)) {
            now.lockedFilter.set(manga, listOf(TriState.ENABLED_IS, TriState.ENABLED_NOT).random(random))
        }
        if (oneIn(3)) {
            val _ = now.kept.update(SeriesKey.of(manga)) {
                all.shuffled(random).take(3).associate { it.url to KeptRow("Moonrise".takeIf { oneIn(2) }) }
            }
        }
        if (oneIn(3)) {
            val uploads = all.groupBy { it.chapterNumber }.values.filter { it.size > 1 }.randomOrNull(random) ?: return
            PickUpload(now.uploads, now.chapters, now.scope)(manga, uploads, uploads.random(random))
        }
    }

    private fun isLocked(chapter: Chapter) =
        !chapter.read && chapter.lastPageRead == 0 && chapter.contentAccess == ContentAccess.Locked

    private suspend fun PinnedApp.updates(ids: Iterable<Long>): Set<Long> {
        val new = ids.flatMap { id ->
            val cover = now.manga(id).asMangaCover()
            now.chaptersOf(id).map {
                UpdatesWithRelations(
                    id, "", it.id, it.name, null, it.url, it.read, it.bookmark, 0, 1, it.dateFetch, cover,
                )
            }
        }
        return now.shown.updates(flowOf(new)).first().mapTo(HashSet()) { it.chapterId }
    }

    @Test
    fun `a locked chapter is gone on with if it is there or begun, else in its other upload unless picked`() = pinned {
        source(1, "Northwind")
        series(1, 1, title = "Moonrise")
        fun chapter(number: Int, group: String) = Chapter.create().copy(
            mangaId = 1,
            url = "/$number/$group",
            number = MangaOrdinal("$number"),
            name = "Chapter $number",
            scanlators = listOf(group),
            sourceOrder = 10L - number,
            read = number == 1,
        )
        val (one, two, other, three) = now.chapters.updateFromRemote(
            emptyList(),
            listOf(chapter(1, "Alpha"), chapter(2, "Alpha"), chapter(2, "Beta"), chapter(3, "Alpha")),
            emptyList(),
        )
        now.history.upsertHistory(HistoryUpdate(one.id, Instant.fromEpochMilliseconds(1), 60_000))
        now.download(three.id)
        val locked = setOf(two.id, three.id)
        now.refresh(
            mangaId = 1,
            // A source lists the newest first
            now.chaptersOf(1).sortedBy { it.sourceOrder }
                .map { if (it.id in locked) it.copy(contentAccess = ContentAccess.Locked) else it },
        )
        now.chaptersOf(1).filter { it.contentAccess == ContentAccess.Locked }.map { it.id }.toSet() shouldBe locked
        val manga = now.manga(1)
        now.uploads.titleMode(manga).set(ChapterUploads.Mode.ONE_PER_CHAPTER.name)
        now.settings.flush()
        now.places.ahead(manga).map { it.id } shouldBe listOf(other.id, three.id)
        PickUpload(now.uploads, now.chapters, now.scope)(manga, listOf(two, other), two)
        now.settings.flush()
        now.places.ahead(manga) shouldBe emptyList()
        // Begun
        now.chapters.update(ChapterUpdate(two.id) { lastPageRead = 3 })
        now.places.ahead(manga).map { it.id } shouldBe listOf(two.id, three.id)
    }

    @Test
    fun `a chapter without a volume isn't passed over`() = pinned {
        source(1, "Northwind")
        series(1, 1, title = "Moonrise")
        data.exec("UPDATE manga SET user_chapter_flags = ? WHERE id = 1", Manga.CHAPTER_SORTING_NUMBER)
        fun chapter(number: Int, volume: String?) = Chapter.create().copy(
            mangaId = 1,
            url = "/$number",
            volume = volume?.let(::MangaOrdinal),
            number = MangaOrdinal("$number"),
            sourceOrder = 10L - number,
            read = number == 5,
        )
        val (five) = now.chapters.updateFromRemote(
            emptyList(),
            listOf(chapter(5, "1"), chapter(6, null), chapter(7, "2")),
            emptyList(),
        )
        now.history.upsertHistory(HistoryUpdate(five.id, Instant.fromEpochMilliseconds(1), 60_000))
        val manga = now.manga(1)
        fun numbers(chapters: List<Chapter>) = chapters.map { "${it.number}" }
        numbers(now.places.ahead(manga)) shouldBe listOf("6", "7")
        numbers(now.nextChapters.await(1, five.id)) shouldBe listOf("6", "7")
        numbers(now.chaptersOf(1).applyFilters(manga, false, now.downloads)) shouldBe listOf("7", "6", "5")
    }

    @Test
    fun `under Downloaded only the reader has what is this series' own, and all of one on the device`() = pinned {
        source(OLD_SOURCE, "Northwind")
        source(LocalSource.ID, "On the device")
        series(OLD, OLD_SOURCE)
        // Of the same title, so in the same folder
        series(NEW, OLD_SOURCE)
        series(3, LocalSource.ID)
        (1..3).forEach {
            chapter(10L + it, OLD, it)
            chapter(20L + it, NEW, it)
            chapter(30L + it, 3, it)
        }
        now.download(12)
        now.download(23)
        now.base.downloadedOnly.set(true)
        suspend fun read(series: Long, opened: Long) = now.reading.of(now.manga(series), opened).map { it.id }.toSet()
        read(OLD, 11) shouldBe setOf(11L, 12L)
        read(NEW, 21) shouldBe setOf(21L, 23L)
        read(3, 31) shouldBe setOf(31L, 32L, 33L)
    }

    @Test
    fun `what is read along with a chapter are its other uploads, of a hidden group too`() = pinned {
        source(OLD_SOURCE, "Northwind")
        series(OLD, OLD_SOURCE)
        chapter(11, OLD, 12, "Alpha") { copy(name = "Chapter 12: The Storm") }
        chapter(12, OLD, 12, "Beta")
        chapter(13, OLD, 7, "Alpha") { copy(name = "Chapter 7 Part 1") }
        chapter(14, OLD, 7, "Alpha") { copy(name = "Chapter 7 Part 2") }
        now.mangas.setExcludedScanlators(OLD, setOf("Beta"))
        suspend fun along(id: Long) = now.reading.duplicates(now.manga(OLD), now.chapter(id)).map { it.id }
        along(11) shouldBe listOf(12L)
        along(13) shouldBe emptyList()
    }

    @Test
    fun `chapters that can't be read end no reading, and nothing is downloaded ahead`() = pinned {
        source(OLD_SOURCE, "Northwind")
        series(OLD, OLD_SOURCE)
        val next = chapter(11, OLD, 1)
        val manga = now.manga(OLD)
        now.reading.ahead(manga, next, 2) shouldBe listOf(next)
        data.exec("ALTER TABLE chapter RENAME TO gone")
        now.reading.ahead(manga, next, 2) shouldBe emptyList()
    }

    @Test
    fun `list, badge, tray, updates, next chapter and Home agree`() = pinned {
        source(1, "Northwind")
        val random = Random(7)
        val ids = 1L..300L
        now.uploads.preferredGroups.set(listOf("Gamma"))
        now.readerPreferences.skipFiltered.set(false)
        ids.forEach { random(it, random) }
        now.settings.flush()
        val badges = now.counts.visible(now.libraryManga.await()).associateBy { it.id }
        val updates = updates(ids)
        assertSoftly {
            ids.forEach { id ->
                val manga = now.manga(id)
                val settings = now.lists.of(manga)
                val handed = now.chapters.getChapterByMangaId(id, applyScanlatorFilter = true)
                val sort = getChapterSort(manga, handed, sortDescending = false)
                fun list(of: List<Chapter>) = ChapterListFilter.apply(of, settings) { it }.sortedWith(sort)
                val list = list(handed)
                withClue("Series $id with $settings") {
                    handed.filter { it.id in updates }.sortedWith(sort) shouldBe list
                    now.shown.only(id, now.nextChapters.await(id)) shouldBe list.filter { !it.read }
                    // Mihon's button to go on goes by the Locked filter too
                    val filtered = handed.applyFilters(manga, false, now.downloads).sortedWith(sort)
                    list.containsAll(filtered) shouldBe true
                    handed.getNextUnread(manga, false, now.downloads) shouldBe filtered.firstOrNull { !it.read }
                    // The reader has the same chapters, in the upload of the group it reads, and a hidden one it opened
                    suspend fun read(opened: Chapter) = now.reading.of(manga, opened.id).also {
                        it.count { chapter -> chapter.id == opened.id } shouldBe 1
                    }.map(::numberOrId)
                    val numbers = list.map(::numberOrId)
                    list.firstOrNull()?.let { read(it) shouldBe numbers }
                    now.chaptersOf(id).firstOrNull { it !in handed }?.let { opened ->
                        read(opened).filter { it != numberOrId(opened) } shouldBe
                            numbers.filter { it != numberOrId(opened) }
                    }

                    // Unread ones a migration brought are listed, but still to match, so nothing counts them
                    val kept = now.kept.shown(manga)
                    val counted = handed.filterNot { !it.read && kept[it.url]?.origin != null }
                    val own = list(counted)
                    val listed = ChapterListFilter.list(counted, settings)
                    val counts = ChapterCounts(
                        total = own.size.toLong(),
                        read = own.count { it.read }.toLong(),
                        // Of any upload, while a row says it of its own
                        bookmarked = own.count { (listed.others(it.id) + it).any(Chapter::bookmark) }.toLong(),
                    )
                    badges.getValue(id).let { ChapterCounts(it.totalChapters, it.readCount, it.bookmarkCount) } shouldBe
                        counts
                    now.places.counts(manga) shouldBe counts

                    // Home goes on from where the series stands, each number once, up to one without an upload that isn't locked
                    val stand = now.places.of(manga)
                    val ahead = now.places.ahead(manga)
                    val at = stand.goesOn?.let(::numberOrId)
                    ahead.firstOrNull()?.let(::numberOrId) shouldBe at
                    if (at == null) return@withClue
                    stand.left shouldBe ahead.size
                    val cells = SameChapter.cells(now.chaptersOf(id))

                    // In All uploads they are rows of their own. One read in a hidden group is read
                    fun isPicked(row: Chapter) = ChapterListFilter.picked(counted, settings, row.id)?.id == row.id
                    fun otherUploads(row: Chapter) = listed.others(row.id).filter { it.read || !isPicked(row) } +
                        cells.single { cell -> cell.any { it.id == row.id } }.filter { it.read || it in own }
                            .sortedByDescending { it.read }
                    val open = own.dropWhile { numberOrId(it) != at }
                        .map { row -> if (isLocked(row)) otherUploads(row).firstOrNull { !isLocked(it) } else row }
                        .takeWhile { it != null }.filterNotNull()
                    ahead.map(::numberOrId) shouldBe open.filter { !it.read }.map(::numberOrId).distinct()
                }
            }
        }
    }
}
