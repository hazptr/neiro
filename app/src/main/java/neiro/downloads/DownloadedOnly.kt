package neiro.downloads

import dev.zacsweers.metro.Inject
import eu.kanade.domain.base.BasePreferences
import eu.kanade.tachiyomi.data.download.DownloadCache
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import neiro.details.sourceTitle
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import tachiyomi.source.local.isLocal

/** What Mihon's Downloaded only leaves of a series to read. */
@Inject
class DownloadedOnly(private val preferences: BasePreferences, private val cache: DownloadCache) {
    /** When it is turned on or off and, while it is on, when a download comes or goes. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val changes: Flow<Unit> = preferences.downloadedOnly.changes()
        .flatMapLatest { isOn -> if (isOn) cache.changes else flowOf(Unit) }
        .drop(1)

    /** The ids of the downloaded ones of [manga]'s [chapters]; null while it is off. */
    suspend fun of(manga: Manga, chapters: List<Chapter>): Set<Long>? {
        if (!preferences.downloadedOnly.get()) return null
        return stored(manga, chapters)
    }

    /** The same, whether it is on or off. */
    suspend fun stored(manga: Manga, chapters: List<Chapter>): Set<Long> {
        if (manga.isLocal()) return chapters.mapTo(HashSet()) { it.id }
        cache.awaitRead()
        return cache.getDownloadedChapterIds(chapters, manga.sourceTitle, manga.source, manga.url)
    }

    companion object {
        /** The [downloaded] ones of [chapters] and the one opened, [chapterId], which the reader can't do without. */
        fun withOpened(chapters: List<Chapter>, downloaded: List<Chapter>, chapterId: Long): List<Chapter> {
            val ids = downloaded.mapTo(HashSet()) { it.id }
            return chapters.filter { it.id in ids || it.id == chapterId }
        }
    }
}
