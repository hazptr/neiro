package neiro.series

import neiro.uploads.ChapterUploadsLegacyPreferences
import neiro.uploads.ChapterUploadsPreferences
import neiro.uploads.GroupListFormat
import tachiyomi.core.common.preference.PreferenceStore

/**
 * Series settings that arrive as app preferences: each setting's own key from older builds
 * (`neiro_uploads_mode_<source>_<url>` and the like, also in older backups) and [SeriesSettingsBackup.KEY], the whole
 * table as a backup carries it. [SeriesSettings] moves them into its table and removes the keys.
 */
internal object SeriesSettingsImport {

    /** Settings whose imported value joins the stored one instead of replacing it. */
    val UNION = setOf(SeriesSettings.UPLOADS_SEEDED)

    /** A setting's key prefix in older builds, followed by `<source>_<url>`, and how its value reads. */
    private class Shape(val name: String, val read: (Any?) -> String?)

    private val SHAPES = mapOf(
        "neiro_uploads_mode_" to Shape(SeriesSettings.UPLOADS_MODE) { (it as? String)?.ifEmpty { null } },
        ChapterUploadsPreferences.TITLE_ORDER_PREFIX to Shape(SeriesSettings.UPLOADS_GROUP_ORDER) { value ->
            (value as? String)?.let(GroupListFormat::decode)?.ifEmpty { null }?.let(GroupListFormat::encode)
        },
        "neiro_uploads_seeded_" to Shape(SeriesSettings.UPLOADS_SEEDED) { value ->
            (value as? Set<*>)?.filterIsInstance<String>()?.ifEmpty { null }?.let(::encodeSet)
        },
    )

    data class Row(val key: SeriesKey, val name: String, val value: String)

    /** The [rows] to store, in order (a later row of one setting wins), and the preference [keys] they came from. */
    data class Plan(val rows: List<Row>, val keys: List<String>)

    /** Whether the preference [key] holds series settings, or upload settings [migrateLegacy] moves. */
    fun handles(key: String) = key == SeriesSettingsBackup.KEY ||
        key == ChapterUploadsLegacyPreferences.PREFERRED_KEY ||
        key == ChapterUploadsLegacyPreferences.BLOCKED_KEY ||
        key.startsWith(ChapterUploadsLegacyPreferences.TITLE_ORDER_PREFIX) ||
        SHAPES.keys.any { key.startsWith(it) }

    /**
     * Older builds' upload settings move to their current keys first: the title order (one name per line) to the
     * current group order key, the comma-separated preferred and blocked groups to their lists.
     */
    fun migrateLegacy(store: PreferenceStore) = ChapterUploadsLegacyPreferences.migrate(store)

    /**
     * What [values] (the app preferences) hold: the backup value's rows first, then each own key's. A key whose value
     * can't be read is removed without a row; a backup value of a later format stays as it is, without rows.
     */
    fun plan(values: Map<String, *>): Plan {
        val rows = ArrayList<Row>()
        val keys = ArrayList<String>()
        if (SeriesSettingsBackup.KEY in values) {
            SeriesSettingsBackup.decode(values[SeriesSettingsBackup.KEY] as? String)?.let {
                keys += SeriesSettingsBackup.KEY
                rows += it
            }
        }
        values.forEach { (key, value) ->
            val prefix = SHAPES.keys.firstOrNull { key.startsWith(it) } ?: return@forEach
            keys += key
            val series = SeriesKey.parse(key.removePrefix(prefix)) ?: return@forEach
            val shape = SHAPES.getValue(prefix)
            shape.read(value)?.let { rows += Row(series, shape.name, it) }
        }
        return Plan(rows, keys)
    }

    /** A set of names as stored: a JSON array, sorted. */
    fun encodeSet(names: Collection<String>): String = GroupListFormat.encode(names.toSortedSet().toList())

    fun decodeSet(text: String): Set<String> = GroupListFormat.decode(text).toSet()

    /** [old] and [new] (stored sets) joined. */
    fun union(old: String?, new: String): String = encodeSet(old?.let(::decodeSet).orEmpty() + decodeSet(new))
}
