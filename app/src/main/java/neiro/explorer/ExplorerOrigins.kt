package neiro.explorer

import neiro.downloads.KeptRow
import neiro.downloads.Place
import neiro.downloads.collisionKey
import neiro.migration.DownloadOrigin
import neiro.migration.MigrationPlan
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ChapterUpdate

/**
 * Move to…'s origin: a series folder as a migration's old entry. Pure.
 *
 * Its downloads are its database series' downloads as a migration finds them ([dbDownloads]), plus a chapter made from
 * its name ([FolderChapters]) for each of its other chapter entries, so nothing stays behind; only those [selected]
 * (by name, `.cbz` and case aside; null: all). Rows are labelled with the source's name ([sourceName], null when the
 * app doesn't know the source: the folder's name without its language tag), told apart by its id ([sourceId], else
 * one made from the folder's name).
 */
internal object ExplorerOrigins {

    fun of(
        place: Place,
        title: String,
        entries: Collection<String>,
        dbDownloads: Map<Chapter, String>,
        selected: Collection<String>?,
        sourceName: String?,
        sourceId: Long?,
        sourceLanguage: String?,
        kept: Map<String, KeptRow>,
    ): DownloadOrigin {
        val (folderLabel, folderLanguage) = FolderChapters.label(place.ref.source)
        val language = sourceLanguage ?: folderLanguage
        val claimed = dbDownloads.values.mapTo(HashSet(), ::collisionKey)
        val others = entries.filter { collisionKey(it) !in claimed }
        val made = FolderChapters.chapters(title, others, language)
        val wanted = selected?.mapTo(HashSet(), ::collisionKey)
        val downloads = (dbDownloads + made).filterValues { wanted == null || collisionKey(it) in wanted }
        return DownloadOrigin(
            place = place,
            title = title,
            names = entries.toSet(),
            downloads = downloads,
            label = sourceName ?: folderLabel,
            sourceId = sourceId ?: FolderChapters.sourceId(place.ref.source),
            language = language,
            kept = kept,
        )
    }

    /**
     * What Move to… hands the listed chapters it merges downloads onto ([plan]'s merges), as Mihon's migration carries
     * chapters: read state and bookmark added, progress forward on an unread chapter; never less read.
     */
    fun carried(plan: MigrationPlan): List<ChapterUpdate> = plan.merges.mapNotNull { (old, onto) ->
        val read = old.read && !onto.read
        val bookmark = old.bookmark && !onto.bookmark
        val progress = !old.read && !onto.read && old.lastPageRead > onto.lastPageRead
        if (!read && !bookmark && !progress) return@mapNotNull null
        ChapterUpdate(onto.id) {
            if (read) this.read = true
            if (bookmark) this.bookmark = true
            if (progress) lastPageRead = old.lastPageRead
        }
    }
}
