package neiro.bgm

import eu.kanade.tachiyomi.source.model.Page

/**
 * A track the reader plays. [id] tells tracks apart and keys the cache: online, the source and the page's `musicKey`,
 * never the url its request resolves to, which may be short-lived; [page] is what the source's `musicRequest` builds
 * that request from. Downloaded, [localUri] is the file the download stored, and its id.
 */
class BgmTrack private constructor(val id: String, val page: Page?, val localUri: String?) {

    override fun equals(other: Any?): Boolean = other is BgmTrack && other.id == id && other.localUri == localUri

    override fun hashCode(): Int = 31 * id.hashCode() + localUri.hashCode()

    override fun toString(): String = "BgmTrack($id)"

    companion object {
        /** The track [page] cues, fetched through the source [sourceId]; null for a page without music. */
        fun online(page: Page, sourceId: Long): BgmTrack? =
            page.musicKey?.let { BgmTrack("$sourceId/$it", page, null) }

        /** A track a download stored at [uri]. */
        fun downloaded(uri: String): BgmTrack = BgmTrack(uri, null, uri)
    }
}
