package neiro.match

import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.ui.manga.ChapterList
import neiro.downloads.KeptRow
import tachiyomi.domain.chapter.model.Chapter

/**
 * Whether [chapter] is an unmatched download: a row a migration brought ([KeptRow.origin], in the series' kept rows
 * [kept]) that has its download ([downloaded]). The one test the chip, the sheet, Match to chapter… and the explorer's
 * Unmatched status share.
 */
fun isUnmatched(chapter: Chapter, kept: Map<String, KeptRow>, downloaded: Boolean): Boolean =
    downloaded && kept[chapter.url]?.origin != null

/** Whether [item] is an unmatched download ([isUnmatched]), as the series page lists it. */
internal fun unmatched(item: ChapterList.Item, kept: Map<String, KeptRow>): Boolean =
    isUnmatched(item.chapter, kept, item.downloadState == Download.State.DOWNLOADED)
