package neiro.series

import android.app.Application
import eu.kanade.tachiyomi.data.backup.models.BackupPreference
import eu.kanade.tachiyomi.data.backup.models.StringPreferenceValue
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import logcat.LogPriority
import mihon.core.metro.metroGraph
import tachiyomi.core.common.util.system.logcat
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * Series settings in backups: the whole table as one app preference, [KEY]. Mihon restores it like any preference
 * and writes it into its own backups, so the settings survive a restore into Mihon and back. Neiro imports it
 * ([SeriesSettingsImport]) once restored.
 */
object SeriesSettingsBackup {

    const val KEY = "pref_neiro_series_settings"

    /**
     * [preferences] (a backup's app settings) with the series settings as [KEY], instead of any series settings
     * preference left in the app preferences (a stale copy, keys of older builds not imported yet).
     */
    fun withSettings(preferences: List<BackupPreference>): List<BackupPreference> {
        val settings = Injekt.get<Application>().metroGraph<SeriesSettingsGraph>().seriesSettings
        return withSettings(preferences, settings.allForBackup())
    }

    internal fun withSettings(
        preferences: List<BackupPreference>,
        settings: Map<SeriesSettings.Slot, String>,
    ): List<BackupPreference> {
        val others = preferences.filter { !SeriesSettingsImport.handles(it.key) }
        // Those go with the series and its chapters (neiro.uploads.UploadPickBackup)
        val here = settings.filterKeys { it.name != SeriesSettings.UPLOADS_PICKS }
        if (here.isEmpty()) return others
        return others + BackupPreference(KEY, StringPreferenceValue(encode(here)))
    }

    internal fun encode(settings: Map<SeriesSettings.Slot, String>): String {
        val series = settings.entries
            .groupBy({ it.key.key }, { it.key.name to it.value })
            .entries
            .sortedWith(compareBy({ it.key.source }, { it.key.url }))
            .map { (key, values) -> Series(key.source, key.url, values.toMap(sortedMapOf())) }
        return json.encodeToString(Settings.serializer(), Settings(FORMAT, series))
    }

    /** The rows of a [KEY] value; none when it can't be read, null when a later build wrote it in a later format. */
    internal fun decode(text: String?): List<SeriesSettingsImport.Row>? {
        if (text == null) return emptyList()
        val format = try {
            json.decodeFromString(Format.serializer(), text).format
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
        if (format != null && format > FORMAT) {
            logcat(LogPriority.WARN) { "Series settings preference in format $format, kept for a later build" }
            return null
        }
        val settings = try {
            json.decodeFromString(Settings.serializer(), text)
        } catch (e: SerializationException) {
            logcat(LogPriority.ERROR, e) { "Unreadable series settings in the app preferences" }
            return emptyList()
        } catch (e: IllegalArgumentException) {
            logcat(LogPriority.ERROR, e) { "Unreadable series settings in the app preferences" }
            return emptyList()
        }
        return settings.series.flatMap { series ->
            series.settings.mapNotNull { (name, value) ->
                val read = SeriesSettingsImport.readStored(name, value)
                if (read == null) logcat(LogPriority.WARN) { "Unreadable series setting $name dropped: \"$value\"" }
                read?.let { SeriesSettingsImport.Row(SeriesKey(series.source, series.url), name, it) }
            }
        }
    }

    private const val FORMAT = 1

    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private class Format(@SerialName("format") val format: Int)

    @Serializable
    private class Settings(
        @SerialName("format") val format: Int,
        @SerialName("series") val series: List<Series>,
    )

    @Serializable
    private class Series(
        @SerialName("source") val source: Long,
        @SerialName("url") val url: String,
        @SerialName("settings") val settings: Map<String, String>,
    )
}
