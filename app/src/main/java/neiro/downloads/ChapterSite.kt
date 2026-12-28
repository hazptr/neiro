package neiro.downloads

import android.content.Context
import eu.kanade.domain.chapter.model.toSChapter
import eu.kanade.domain.manga.model.toSManga
import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.ui.webview.WebViewActivity

/** The website of a queued chapter. */
internal class ChapterSite private constructor(private val download: Download) {

    /** Opens the chapter there, else its series. */
    fun open(context: Context) {
        val source = download.source
        val url = sequenceOf(
            { source.getChapterUrl(download.chapter.toSChapter()) },
            { source.getMangaUrl(download.manga.toSManga()) },
            { source.getHomeUrl() },
        ).firstNotNullOfOrNull { find -> runCatching(find).getOrNull()?.takeIf { it.isNotBlank() } } ?: return
        context.startActivity(WebViewActivity.newIntent(context, url, source.id, download.manga.title))
    }

    companion object {
        /** Null for a source without a site. */
        fun of(download: Download): ChapterSite? = ChapterSite(download)
            .takeIf { runCatching { download.source.getHomeUrl() }.getOrNull().isNullOrBlank().not() }
    }
}
