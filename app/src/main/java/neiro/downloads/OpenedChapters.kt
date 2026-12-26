package neiro.downloads

import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import mihon.core.metro.metroGraph
import mihon.domain.chapter.interactor.FilterChaptersForDownload
import neiro.live.isSold
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.download.service.DownloadPreferences
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.manga.model.Manga
import kotlin.time.Clock
import kotlin.time.Instant

@ContributesTo(AppScope::class)
interface OpenedChaptersGraph {
    val getChaptersByMangaId: GetChaptersByMangaId
    val filterChaptersForDownload: FilterChaptersForDownload
    val downloadPreferences: DownloadPreferences
    val libraryPreferences: LibraryPreferences
}

/**
 * Chapters that were locked at the last library update and aren't anymore: they are downloaded as new ones are. Made
 * before an update notes its own time.
 */
class OpenedChapters internal constructor(private val graph: OpenedChaptersGraph) {

    constructor(context: Context) : this(context.metroGraph<OpenedChaptersGraph>())

    private val lastUpdate = Instant.fromEpochMilliseconds(graph.libraryPreferences.lastUpdatedTimestamp.get())

    /** The ids of [manga]'s locked chapters before it's updated; none while new chapters aren't downloaded. */
    suspend fun locked(manga: Manga): Set<Long> =
        if (graph.downloadPreferences.downloadNewChapters.get()) {
            graph.getChaptersByMangaId.await(manga.id).filter { it.isSold(lastUpdate) }.mapTo(HashSet()) { it.id }
        } else {
            emptySet()
        }

    /** The ones of [locked] to download now that [manga] is updated. */
    suspend fun toDownload(manga: Manga, locked: Set<Long>): List<Chapter> {
        if (locked.isEmpty()) return emptyList()
        val now = Clock.System.now()
        val opened = graph.getChaptersByMangaId.await(manga.id).filter {
            it.id in locked && !it.read && !it.isSold(now)
        }
        return graph.filterChaptersForDownload.await(manga, opened)
    }
}
