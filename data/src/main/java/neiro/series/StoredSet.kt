package neiro.series

import neiro.uploads.GroupListFormat

/** A set of names as a series' settings have it: a JSON array, sorted. */
object StoredSet {
    fun encode(names: Collection<String>): String = GroupListFormat.encode(names.toSortedSet().toList())

    fun decode(text: String): Set<String> = GroupListFormat.decode(text).toSet()

    /** Null when it can't be read. */
    fun decodeOrNull(text: String): Set<String>? = GroupListFormat.decodeOrNull(text)?.toSet()

    /** [old] and [new], as stored, joined. */
    fun union(old: String?, new: String): String = encode(old?.let(::decode).orEmpty() + decode(new))
}
