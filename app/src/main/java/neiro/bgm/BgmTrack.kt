package neiro.bgm

/**
 * A track the reader plays: a page's `backgroundMusicUrl` online, or the file a download stored for it.
 * [id] keys the cache and tells tracks apart; it is the source's URL even when [url] points at a local copy.
 */
data class BgmTrack(val id: String, val url: String) {
    constructor(url: String) : this(url, url)
}
