@file:Suppress("PropertyName")

package eu.kanade.tachiyomi.source.model

import kotlinx.serialization.json.JsonObject
import mihon.core.common.extensions.EMPTY

class SMangaImpl : SManga {

    override lateinit var url: String

    override lateinit var title: String

    override var thumbnail_url: String? = null

    override var artist: String? = null

    override var author: String? = null

    override var status: Int = 0

    override var description: String? = null

    override var genre: String? = null

    override var update_strategy: UpdateStrategy = UpdateStrategy.ALWAYS_UPDATE

    override var initialized: Boolean = false

    override var memo: JsonObject = JsonObject.EMPTY

    override var altTitles: List<String> = emptyList()

    override var banner: String? = null

    override var language: String? = null

    override var originalLanguage: String? = null

    override var contentRating: SManga.ContentRating? = null

    @Transient
    internal var explicitGenres: List<String>? = null

    override var genres: List<String>
        get() = explicitGenres
            ?: genre?.split(", ")?.map { it.trim() }?.filterNot { it.isBlank() }?.distinct()
            ?: emptyList()
        set(value) {
            explicitGenres = value
        }

    override var readingMode: SManga.ReadingMode? = null

    @Transient
    override var rating: SManga.Rating? = null

    // Nullable behind the scenes: Java deserialization skips initializers and leaves transient fields null
    @Transient
    private var trackerIds: Map<SManga.Tracker, String>? = null

    override var trackers: Map<SManga.Tracker, String>
        get() = trackerIds ?: emptyMap()
        set(value) {
            trackerIds = value
        }

    @Transient
    private var externalLinkList: List<SManga.ExternalLink>? = null

    override var externalLinks: List<SManga.ExternalLink>
        get() = externalLinkList ?: emptyList()
        set(value) {
            externalLinkList = value
        }

    @Transient
    private var extraInfoList: List<SManga.ExtraInfo>? = null

    override var extraInfo: List<SManga.ExtraInfo>
        get() = extraInfoList ?: emptyList()
        set(value) {
            extraInfoList = value
        }

    @Transient
    private var statsValue: SManga.Stats? = null

    override var stats: SManga.Stats
        get() = statsValue ?: SManga.Stats()
        set(value) {
            statsValue = value
        }
}
