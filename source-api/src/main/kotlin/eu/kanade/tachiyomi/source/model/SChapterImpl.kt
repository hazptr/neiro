@file:Suppress("PropertyName")

package eu.kanade.tachiyomi.source.model

import kotlinx.serialization.json.JsonObject
import mihon.core.common.extensions.EMPTY

class SChapterImpl : SChapter {

    override lateinit var url: String

    override lateinit var name: String

    override var chapter_number: Float = -1f

    override var scanlator: String? = null

    override var date_upload: Long = 0

    override var memo: JsonObject = JsonObject.EMPTY

    override var number: String? = null

    override var volume: String? = null

    override var scanlators: List<String> = emptyList()

    override var language: String? = null

    // Nullable behind the scenes: Java deserialization skips initializers and leaves transient fields null
    @Transient
    private var access: SChapter.ContentAccess? = null

    override var contentAccess: SChapter.ContentAccess
        get() = access ?: SChapter.ContentAccess.Open
        set(value) {
            access = value
        }

    override var note: String? = null

    @Transient
    override var thumbnail: SChapter.Thumbnail? = null

    @Transient
    private var statsValue: SChapter.Stats? = null

    override var stats: SChapter.Stats
        get() = statsValue ?: SChapter.Stats()
        set(value) {
            statsValue = value
        }

    override var backgroundMusic: Boolean = false
}
