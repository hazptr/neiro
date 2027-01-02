package neiro.story

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import mihon.core.metro.metroGraph
import neiro.series.SeriesSettingStore
import neiro.series.SeriesSettingStore.Pin
import neiro.series.SeriesSettings
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.core.common.preference.Preference
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.manga.model.Manga
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * Whether a series' page lists its chapters from your place, or as Mihon's sort of the series says: the series' own
 * choice, else the default (from your place) unless the series has a sort that isn't the app's.
 */
@SingleIn(AppScope::class)
class ChapterOrderPreferences internal constructor(
    private val preferences: SharedPreferences,
    private val seriesSettings: SeriesSettingStore,
    private val library: LibraryPreferences,
) {
    @Inject
    constructor(context: Context, seriesSettings: SeriesSettingStore, library: LibraryPreferences) : this(
        PreferenceManager.getDefaultSharedPreferences(context),
        seriesSettings,
        library,
    )

    val byDefault: Preference<Boolean> = AndroidPreferenceStore(preferences).getBoolean(DEFAULT_KEY, true)

    /** Whether a page opens with the chapters before your place folded. */
    val foldRead: Preference<Boolean> = AndroidPreferenceStore(preferences).getBoolean("pref_neiro_fold_read", true)

    private fun choice(manga: Manga): Preference<Boolean?> = seriesSettings.preference(
        manga,
        SeriesSettings.CHAPTERS_FROM_PLACE,
        default = null,
        encode = { it?.toString() },
        decode = { it.toBooleanStrictOrNull() },
    )

    fun isFromPlace(manga: Manga): Boolean = rule(choice(manga).get(), byDefault.get(), hasOwnSort(manga))

    fun changes(manga: Manga): Flow<Boolean> =
        combine(choice(manga).changes(), byDefault.changes()) { choice, byDefault ->
            rule(choice, byDefault, hasOwnSort(manga))
        }

    fun set(manga: Manga, fromPlace: Boolean) = choice(manga).set(fromPlace)

    fun reset(manga: Manga) = choice(manga).delete()

    /**
     * What [manga] shows becomes the default, and its sort the app's: to be called before the app's changes. With
     * [applyToExisting] every library series follows; without, they keep what they show now.
     */
    suspend fun setAsDefault(manga: Manga, applyToExisting: Boolean) {
        val old = byDefault.get()
        val new = isFromPlace(manga)
        val oldSort = library.sortChapterBySourceOrNumber.get() or library.sortChapterByAscendingOrDescending.get()
        val newSort = manga.chapterFlags and SORT_MASK
        // Without a choice only the series with the default's sort are from your place: these no longer would be, and those
        // now would
        val pins = listOfNotNull(
            Pin("true", SORT_MASK, oldSort).takeIf { old },
            Pin("false", SORT_MASK, newSort).takeIf { new },
        )
        seriesSettings.changeDefault(
            manga,
            SeriesSettings.CHAPTERS_FROM_PLACE,
            applyToExisting,
            commitDefault = {
                // Its sort first: with the old one the page would change its order for a moment
                library.setChapterSettingsDefault(manga)
                preferences.edit().putBoolean(DEFAULT_KEY, new).commit()
            },
            restoreDefault = { byDefault.set(old) },
            pins = if (old == new && oldSort == newSort) emptyList() else pins,
        )
    }

    private fun hasOwnSort(manga: Manga): Boolean = manga.chapterFlags and SORT_MASK !=
        library.sortChapterBySourceOrNumber.get() or library.sortChapterByAscendingOrDescending.get()

    companion object {
        const val DEFAULT_KEY = "pref_neiro_chapters_from_place"

        private const val SORT_MASK = Manga.CHAPTER_SORTING_MASK or Manga.CHAPTER_SORT_DIR_MASK

        internal fun rule(choice: Boolean?, byDefault: Boolean, hasOwnSort: Boolean): Boolean =
            choice ?: (byDefault && !hasOwnSort)

        val instance: ChapterOrderPreferences by lazy {
            Injekt.get<Application>().metroGraph<ChapterOrderGraph>().chapterOrderPreferences
        }
    }
}

@ContributesTo(AppScope::class)
interface ChapterOrderGraph {
    val chapterOrderPreferences: ChapterOrderPreferences
}
