@file:Suppress("PropertyName")

package eu.kanade.tachiyomi.source.model

import kotlinx.serialization.json.JsonObject
import java.io.Serializable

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

    var locked: Boolean

    var note: String?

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
        locked = other.locked
        note = other.note
    }

    companion object {
        fun create(): SChapter {
            return SChapterImpl()
        }
    }
}
