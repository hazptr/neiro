@file:Suppress("PropertyName")

package eu.kanade.tachiyomi.source.model

import kotlinx.serialization.json.JsonObject
import java.io.Serializable
import kotlin.time.Instant

interface SChapter : Serializable {

    var url: String

    var name: String

    var chapter_number: Float

    var scanlator: String?

    var date_upload: Long

    /**
     * Extra metadata associated with the chapter.
     *
     * The JSON object is not visible to users and intended for internal or source-specific
     * purposes. Apps may define their own namespaced keys (e.g., `"mihon.*"`) for sources to populate.
     *
     * This allows apps to attach and ask for custom information without affecting the visible
     * chapter data.
     *
     * @since tachiyomix 1.6
     */
    var memo: JsonObject

    // Members of the extensions lib's preview API (tachiyomix 1.7 and keiyoushi metadata).

    var number: String?

    var volume: String?

    var scanlators: List<String>

    var language: String?

    var contentAccess: ContentAccess

    var note: String?

    var thumbnail: Thumbnail?

    /**
     * The keiyoushi preview stub's `var thumbnail: ThumbnailInfo?`: same JVM names as [thumbnail], other types, so
     * extensions built against either link. Both read and write the same thumbnail.
     */
    @Suppress("INAPPLICABLE_JVM_NAME")
    @JvmName("getThumbnail")
    fun getThumbnailInfo(): ThumbnailInfo?

    @Suppress("INAPPLICABLE_JVM_NAME")
    @JvmName("setThumbnail")
    fun setThumbnailInfo(value: ThumbnailInfo?)

    fun copyFrom(other: SChapter) {
        name = other.name
        url = other.url
        date_upload = other.date_upload
        chapter_number = other.chapter_number
        scanlator = other.scanlator
        memo = other.memo
        number = other.number
        volume = other.volume
        scanlators = other.scanlators
        language = other.language
        contentAccess = other.contentAccess
        note = other.note
        thumbnail = other.thumbnail
    }

    /** [url]: absolute URL of the image; [aspectRatio]: width divided by height. */
    class Thumbnail(
        val url: String,
        val aspectRatio: Double = 1.0,
    )

    sealed interface ContentAccess {
        data object Open : ContentAccess

        data object Unlocked : ContentAccess

        data object Locked : ContentAccess

        data class Scheduled(val unlockAt: Instant) : ContentAccess
    }

    companion object {
        fun create(): SChapter {
            return SChapterImpl()
        }
    }
}
