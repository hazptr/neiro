package eu.kanade.tachiyomi.source.model

@Suppress("UNUSED")
class SMangaUpdate(val manga: SManga, val chapters: List<SChapter>) {

    private var eagerRelated: List<SManga>? = null

    /** With titles the source relates to [manga]. */
    constructor(manga: SManga, chapters: List<SChapter>, related: List<SManga>?) : this(manga, chapters) {
        eagerRelated = related
    }

    /** Titles the source relates to [manga], or null if it gave none. */
    val related: (suspend () -> List<SManga>)?
        get() = eagerRelated?.let { list -> { list } }
}
