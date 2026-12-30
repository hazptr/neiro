package neiro.uploads

import tachiyomi.core.common.preference.PreferenceStore

/**
 * Moves older Neiro builds' upload settings to their list keys: preferred and blocked groups were comma-separated
 * text, a title's order one name per line. The series settings import runs it at each load and whenever an old key
 * arrives (a restored older backup); the old values win over the new keys, being the newer data then.
 */
internal object ChapterUploadsLegacyPreferences {

    const val PREFERRED_KEY = "pref_neiro_uploads_preferred_groups"
    const val BLOCKED_KEY = "pref_neiro_uploads_blocked_groups"
    const val TITLE_ORDER_PREFIX = "neiro_uploads_order_"

    /** What the old [values] (a store's keys and values) become: new key to its list or set, old keys to delete. */
    data class Moves(val lists: Map<String, List<String>>, val sets: Map<String, Set<String>>, val old: List<String>)

    fun plan(values: Map<String, *>): Moves {
        val lists = HashMap<String, List<String>>()
        val sets = HashMap<String, Set<String>>()
        val old = ArrayList<String>()
        values.forEach { (key, value) ->
            if (value !is String) return@forEach
            when {
                key == PREFERRED_KEY -> lists[ChapterUploadsPreferences.PREFERRED_KEY] = commaSeparated(value)

                key == BLOCKED_KEY -> sets[ChapterUploadsPreferences.BLOCKED_KEY] = commaSeparated(value).toSet()

                key.startsWith(TITLE_ORDER_PREFIX) -> {
                    val titleKey = key.removePrefix(TITLE_ORDER_PREFIX)
                    lists[ChapterUploadsPreferences.titleOrderKey(titleKey)] = value.lines().filter { it.isNotBlank() }
                }

                else -> return@forEach
            }
            old += key
        }
        return Moves(lists, sets, old)
    }

    fun migrate(store: PreferenceStore) {
        val moves = plan(store.getAll())
        if (moves.old.isEmpty()) return
        moves.lists.forEach { (key, groups) ->
            val preference = store.groupList(key)
            if (groups.isEmpty()) preference.delete() else preference.set(groups)
        }
        moves.sets.forEach { (key, groups) ->
            val preference = store.getStringSet(key)
            if (groups.isEmpty()) preference.delete() else preference.set(groups)
        }
        moves.old.forEach { store.getString(it).delete() }
    }

    private fun commaSeparated(text: String): List<String> = ChapterUploads.distinctGroups(text.split(','))
}
