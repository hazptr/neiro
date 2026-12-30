package neiro.pins

import eu.kanade.domain.chapter.model.applyFilters
import eu.kanade.tachiyomi.util.chapter.getNextUnread
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import neiro.downloads.KeptRow
import neiro.library.SeriesKey
import neiro.place.numberOrId
import neiro.uploads.ChapterCounts
import neiro.uploads.ChapterListCounts
import neiro.uploads.ChapterListFilter
import neiro.uploads.ChapterUploads
import neiro.uploads.SeriesListFilter
import neiro.uploads.ShownUploads
import neiro.uploads.UploadPicks
import neiro.uploads.set
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import tachiyomi.core.common.preference.TriState
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ContentAccess
import tachiyomi.domain.chapter.service.getChapterSort
import tachiyomi.domain.history.model.HistoryUpdate
import tachiyomi.domain.manga.model.asMangaCover
import tachiyomi.domain.updates.model.UpdatesWithRelations
import kotlin.random.Random
import kotlin.time.Instant

/** Which chapters a series shows is said in many places: here for random series with random settings, all agree. */
@ExtendWith(PinnedApp.Phone::class)
class SameListTest {

    private val groups = listOf("Alpha", "Beta", "Gamma", "Delta")

    private suspend fun PinnedApp.random(id: Long, random: Random) {
        fun oneIn(times: Int) = random.nextInt(times) == 0
        series(id, 1, title = "Series $id")
        val count = random.nextInt(1, 25)
        val readTo = random.nextInt(-3, count)
        val hasCopies = !oneIn(3)
        val rows = (1..count).flatMap { n ->
            List(if (hasCopies) random.nextInt(1, 4) else 1) { upload ->
                val isRead = n <= readTo && !oneIn(6)
                Chapter.create().copy(
                    mangaId = id,
                    url = "/$id/$n/$upload",
                    number = if (oneIn(50)) null else "$n",
                    name = if (oneIn(6)) "Chapter $n special 1" else "Chapter $n",
                    scanlators = groups.shuffled(random).take(listOf(0, 1, 1, 1, 1, 1, 2).random(random)),
                    language = listOf(null, "en", "en", "en", "fr", "es").random(random),
                    volume = "${n / 10 + 1}".takeIf { oneIn(5) },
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
            UploadPicks.set(manga, uploads, uploads.random(random))
        }
    }

    private suspend fun PinnedApp.updates(ids: Iterable<Long>): Set<Long> {
        val new = ids.flatMap { id ->
            val cover = now.manga(id).asMangaCover()
            now.chaptersOf(id).map {
                UpdatesWithRelations(
                    id, "", it.id, it.name, null, it.url, it.read, it.bookmark, 0, 1, it.dateFetch, cover,
                )
            }
        }
        return ShownUploads.updates(flowOf(new)).first().mapTo(HashSet()) { it.chapterId }
    }

    @Test
    fun `list, badge, tray, updates, next chapter and Home agree`() = pinned {
        source(1, "Northwind")
        val random = Random(7)
        val ids = 1L..300L
        now.uploads.preferredGroups.set(listOf("Gamma"))
        ids.forEach { random(it, random) }
        now.settings.flush()
        val badges = ChapterListCounts.visible(now.libraryManga.await()).associateBy { it.id }
        val updates = updates(ids)
        assertSoftly {
            ids.forEach { id ->
                val manga = now.manga(id)
                val settings = SeriesListFilter.of(manga)
                val sort = getChapterSort(manga, sortDescending = false)
                fun list(of: List<Chapter>) = SeriesListFilter.apply(of, manga) { it }.sortedWith(sort)
                val handed = now.chapters.getChapterByMangaId(id, applyScanlatorFilter = true)
                val list = list(handed)
                withClue("Series $id with $settings") {
                    handed.filter { it.id in updates }.sortedWith(sort) shouldBe list
                    ShownUploads.only(id, now.nextChapters.await(id)) shouldBe list.filter { !it.read }
                    // Mihon's button to go on and Home's count of what is left go by the Locked filter too
                    val filtered = handed.applyFilters(manga, false, now.downloads).sortedWith(sort)
                    list.containsAll(filtered) shouldBe true
                    handed.getNextUnread(manga, false, now.downloads) shouldBe filtered.firstOrNull { !it.read }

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

                    // Home goes on from where the series stands, each number once
                    val place = now.places.of(manga)
                    val at = place.goesOn?.let(::numberOrId) ?: return@withClue
                    val ahead = own.dropWhile { numberOrId(it) != at }.filter { !it.read }.map(::numberOrId).distinct()
                    place.ahead.map(::numberOrId) shouldBe ahead
                }
            }
        }
    }

    @Test
    fun `the badge counts uploads of one number once, however it is written`() = pinned {
        source(1, "Northwind")
        series(OLD, 1)
        val uploads = listOf("5" to "Alpha", "5.0" to "Beta").map { (number, group) ->
            Chapter.create().copy(mangaId = OLD, url = "/$number", number = number, scanlators = listOf(group))
        }
        now.chapters.updateFromRemote(emptyList(), uploads, emptyList()).size shouldBe 2
        ChapterListCounts.visible(now.libraryManga.await()).single().totalChapters shouldBe 1
    }
}
