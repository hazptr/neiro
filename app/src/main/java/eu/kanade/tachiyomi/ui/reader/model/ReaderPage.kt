package eu.kanade.tachiyomi.ui.reader.model

import eu.kanade.tachiyomi.source.model.Page
import java.io.InputStream

open class ReaderPage(
    @Suppress("OVERRIDE_DEPRECATION")
    override val index: Int,
    url: String = "",
    imageUrl: String? = null,
    musicKey: String? = null,
    var stream: (() -> InputStream)? = null,
) : Page(url, imageUrl, musicKey) {

    val number: Int
        get() = index + 1

    open lateinit var chapter: ReaderChapter

    /** Backing file name, when known. Lets offline loaders match bgm cues by name, not index. */
    var name: String? = null

    /** Uri of the track saved with the chapter, played instead of requesting [musicKey]. */
    var musicFile: String? = null

    /** Set by a viewer before the download; filled during [Page.State.DownloadImage]. */
    @Volatile
    var downloadStream: DownloadStream? = null
}
