package neiro.series

import neiro.chapters.LockedFilterPreferences
import neiro.library.SeriesKey
import neiro.preview.ChapterLanguageDisplay
import neiro.thumbnails.ChapterThumbnailPreferences
import neiro.thumbnails.ChapterThumbnails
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
    val UNION = setOf(
        SeriesSettings.UPLOADS_SEEDED,
        SeriesSettings.TRACKERS_UNLINKED,
        SeriesSettings.TRACKERS_MATCHED,
        SeriesSettings.TRACKING_ASKED,
    )

    /**
     * A setting's key prefix in older builds, followed by `<source>_<url>`, and how its value reads: [stored] from the
     * table's text form, [read] from the preference's value. Both return null for a value that can't be read.
     */
    private class Shape(
        val name: String,
        val stored: (String) -> String?,
        val read: (Any?) -> String? = { (it as? String)?.let(stored) },
    )

    private val SHAPES = mapOf(
        "neiro_uploads_mode_" to Shape(SeriesSettings.UPLOADS_MODE, stored = { it.ifEmpty { null } }),
        ChapterUploadsPreferences.TITLE_ORDER_PREFIX to Shape(
            SeriesSettings.UPLOADS_GROUP_ORDER,
            stored = { GroupListFormat.decode(it).ifEmpty { null }?.let(GroupListFormat::encode) },
        ),
        "neiro_uploads_seeded_" to Shape(
            SeriesSettings.UPLOADS_SEEDED,
            stored = { decodeSet(it).ifEmpty { null }?.let(::encodeSet) },
            read = { value -> (value as? Set<*>)?.filterIsInstance<String>()?.ifEmpty { null }?.let(::encodeSet) },
        ),
        ChapterThumbnailPreferences.TITLE_PREFIX to Shape(
            SeriesSettings.CHAPTER_THUMBNAILS,
            stored = { it.takeIf { it == ChapterThumbnails.SHOWN || it == ChapterThumbnails.HIDDEN } },
        ),
    )

    /** How each setting's value reads from the table's text form, null when it can't be read. */
    private val STORED: Map<String, (String) -> String?> = SHAPES.values.associate { it.name to it.stored } + mapOf(
        SeriesSettings.CHAPTER_LANGUAGE_DISPLAY to { value ->
            value.takeIf { ChapterLanguageDisplay.entries.any { it.value == value } }
        },
        SeriesSettings.CHAPTERS_FROM_PLACE to { value -> value.toBooleanStrictOrNull()?.toString() },
        SeriesSettings.CHAPTERS_LOCKED to { value -> value.takeIf { it in LockedFilterPreferences.VALUES } },
        SeriesSettings.CHAPTER_LANGUAGES_HIDDEN to { value -> decodeSet(value).ifEmpty { null }?.let(::encodeSet) },
        SeriesSettings.TRACKERS_UNLINKED to { value -> decodeSet(value).ifEmpty { null }?.let(::encodeSet) },
        SeriesSettings.TRACKERS_MATCHED to { value -> decodeSet(value).ifEmpty { null }?.let(::encodeSet) },
        SeriesSettings.TRACKING_ASKED to { value -> decodeSet(value).ifEmpty { null }?.let(::encodeSet) },
        SeriesSettings.TRACKING_SCORE to { value -> value.toIntOrNull()?.takeIf { it in 1..10 }?.toString() },
    )

    /**
     * [value] of the setting [name] in the table's form, as a backup carries it; null when it can't be read. A name this
     * build doesn't know is kept as it is.
     */
    fun readStored(name: String, value: String): String? {
        val stored = STORED[name] ?: return value
        return stored(value)
    }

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
            val series = seriesKey(key.removePrefix(prefix)) ?: return@forEach
            val shape = SHAPES.getValue(prefix)
            shape.read(value)?.let { rows += Row(series, shape.name, it) }
        }
        return Plan(rows, keys)
    }

    /** The series of the `<source>_<url>` key older builds put in preference names; null when it isn't one. */
    private fun seriesKey(titleKey: String): SeriesKey? {
        val source = titleKey.substringBefore('_', missingDelimiterValue = "").toLongOrNull() ?: return null
        return SeriesKey(source, titleKey.substringAfter('_'))
    }

    /** A set of names as stored: a JSON array, sorted. */
    fun encodeSet(names: Collection<String>): String = GroupListFormat.encode(names.toSortedSet().toList())

    fun decodeSet(text: String): Set<String> = GroupListFormat.decode(text).toSet()

    /** [old] and [new] (stored sets) joined. */
    fun union(old: String?, new: String): String = encodeSet(old?.let(::decodeSet).orEmpty() + decodeSet(new))
}
