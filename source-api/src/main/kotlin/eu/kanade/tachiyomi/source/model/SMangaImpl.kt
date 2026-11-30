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

    override var language: String? = null

    override var originalLanguage: String? = null

    override var sexualContent: SManga.SexualContent = SManga.SexualContent.Safe

    override var score: Int? = null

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

    override var trackers: Map<String, String> = emptyMap()

    @Transient
    override var links: List<SManga.Link> = emptyList()
}
