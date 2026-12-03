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

    @Suppress("INAPPLICABLE_JVM_NAME")
    @JvmName("getThumbnail")
    override fun getThumbnailInfo(): ThumbnailInfo? = thumbnail?.let { ThumbnailInfo(it.url, it.aspectRatio) }

    @Suppress("INAPPLICABLE_JVM_NAME")
    @JvmName("setThumbnail")
    override fun setThumbnailInfo(value: ThumbnailInfo?) {
        thumbnail = value?.url?.let { SChapter.Thumbnail(it, value.aspectRatio) }
    }
}
