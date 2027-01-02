package neiro.uploads

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** An ordered list of group names as a JSON array, so a name may hold any character. */
object GroupListFormat {
    private val serializer = ListSerializer(String.serializer())

    fun encode(groups: List<String>): String = Json.encodeToString(serializer, groups)

    fun decode(text: String): List<String> = decodeOrNull(text).orEmpty()

    /** Null when it can't be read. */
    fun decodeOrNull(text: String): List<String>? = try {
        Json.decodeFromString(serializer, text)
    } catch (_: IllegalArgumentException) {
        null
    }
}
