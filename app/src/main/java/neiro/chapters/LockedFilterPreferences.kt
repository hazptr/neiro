package neiro.chapters

import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import neiro.library.SeriesKey
import neiro.series.SeriesSettingStore
import neiro.series.SeriesSettingStore.Pin
import neiro.series.SeriesSettings
import neiro.uploads.SeriesLists
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.TriState
import tachiyomi.domain.manga.model.Manga

/**
 * A series' Locked filter: its own choice, else the default (off), kept and set as default the way
 * [neiro.thumbnails.ChapterThumbnailPreferences] keeps the thumbnails choice. Not in Mihon's `chapterFlags`: Mihon and
 * its forks share that field through backups, may give any free bit a meaning of their own, and clear the bits they
 * don't know when they set the defaults.
 */
@SingleIn(AppScope::class)
class LockedFilterPreferences internal constructor(
    private val preferences: SharedPreferences,
    private val seriesSettings: SeriesSettingStore,
) {

    @Inject
    constructor(context: Context, seriesSettings: SeriesSettingStore) : this(
        PreferenceManager.getDefaultSharedPreferences(context),
        seriesSettings,
    )

    private val byDefault: Preference<String> = AndroidPreferenceStore(preferences).getString(DEFAULT_KEY, OFF)

    /** The series' own choice; empty for the default. */
    private fun choice(manga: Manga): Preference<String> = seriesSettings.preference(
        manga,
        SeriesSettings.CHAPTERS_LOCKED,
        default = "",
        encode = { it.ifEmpty { null } },
        decode = { it },
    )

    fun filter(manga: Manga): TriState = filterOf(choice(manga).get().ifEmpty { byDefault.get() })

    /** A choice equal to the default is not kept, so the series follows it. */
    fun set(manga: Manga, filter: TriState) = choice(manga).set(filter.value.takeIf { it != byDefault.get() }.orEmpty())

    fun reset(manga: Manga) = choice(manga).delete()

    /**
     * [target] takes over what [current] has, as a migration does with Mihon's filters. Part of the caller's database
     * transaction when there is one ([SeriesSettings.copy]).
     */
    suspend fun copy(current: Manga, target: Manga) =
        seriesSettings.copy(SeriesKey.of(current), SeriesKey.of(target), SeriesSettings.CHAPTERS_LOCKED)

    /** The chapter settings' "Set as default", as [SeriesSettingStore.changeDefault] does it. */
    suspend fun setAsDefault(manga: Manga, applyToExisting: Boolean) {
        val old = byDefault.get()
        val new = filter(manga).value
        seriesSettings.changeDefault(
            manga,
            SeriesSettings.CHAPTERS_LOCKED,
            applyToExisting,
            pins = listOfNotNull(old.takeIf { it != new }?.let(::Pin)),
            following = new,
            commitDefault = { preferences.edit().putString(DEFAULT_KEY, new).commit() },
            restoreDefault = { byDefault.set(old) },
        )
    }

    companion object {
        const val DEFAULT_KEY = "pref_neiro_chapters_locked"

        private const val OFF = "off"
        private const val ONLY = "only"
        private const val WITHOUT = "without"

        /** The values a choice is stored as. */
        internal val VALUES = setOf(OFF, ONLY, WITHOUT)

        private val TriState.value: String
            get() = when (this) {
                TriState.DISABLED -> OFF
                TriState.ENABLED_IS -> ONLY
                TriState.ENABLED_NOT -> WITHOUT
            }

        private fun filterOf(value: String): TriState = TriState.entries.firstOrNull { it.value == value }
            ?: TriState.DISABLED

        /** For Mihon code without a context. */
        val instance: LockedFilterPreferences get() = SeriesLists.graph.lockedFilterPreferences
    }
}
