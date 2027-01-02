package neiro.preview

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
import neiro.series.StoredSet
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.core.common.preference.Preference
import tachiyomi.domain.manga.model.Manga
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * How a title's chapter rows name their language ([ChapterLanguageDisplay]), and the languages whose chapters it
 * hides. The display is the title's own choice, else the default (Name), kept and set as default the way
 * [neiro.thumbnails.ChapterThumbnailPreferences] keeps the thumbnails choice. The hidden languages are the title's
 * alone. Both are [SeriesSettings]; the default is an app preference.
 */
@SingleIn(AppScope::class)
class ChapterLanguagePreferences internal constructor(
    private val preferences: SharedPreferences,
    private val seriesSettings: SeriesSettingStore,
) {

    /** The app preferences Mihon's preference store reads, so its preferences hear of a [SharedPreferences] commit. */
    @Inject
    constructor(context: Context, seriesSettings: SeriesSettingStore) : this(
        PreferenceManager.getDefaultSharedPreferences(context),
        seriesSettings,
    )

    val defaultDisplay: Preference<String> =
        AndroidPreferenceStore(preferences).getString(DEFAULT_KEY, ChapterLanguageDisplay.NAME.value)

    /** The title's own display's value; empty for the default. */
    fun title(manga: Manga): Preference<String> = seriesSettings.preference(
        manga,
        SeriesSettings.CHAPTER_LANGUAGE_DISPLAY,
        default = "",
        encode = { it.ifEmpty { null } },
        decode = { it },
    )

    /** The title's hidden languages, as [languageKey]s. */
    fun hidden(manga: Manga): Preference<Set<String>> = seriesSettings.preference(
        manga,
        SeriesSettings.CHAPTER_LANGUAGES_HIDDEN,
        default = emptySet(),
        encode = { it.ifEmpty { null }?.let(StoredSet::encode) },
        decode = StoredSet::decode,
    )

    fun display(manga: Manga): ChapterLanguageDisplay =
        ChapterLanguageDisplay.of(title(manga).get(), defaultDisplay.get())

    fun displayChanges(manga: Manga): Flow<ChapterLanguageDisplay> =
        combine(title(manga).changes(), defaultDisplay.changes()) { choice, default ->
            ChapterLanguageDisplay.of(choice, default)
        }

    /** Sets the title's display. A choice equal to the default is not kept, so the title follows it. */
    fun setDisplay(manga: Manga, display: ChapterLanguageDisplay) {
        title(manga).set(ChapterLanguageDisplay.choiceFor(display, ChapterLanguageDisplay.of(defaultDisplay.get())))
    }

    /** The chapter settings' Reset: the title follows the default display and hides no language. */
    fun reset(manga: Manga) {
        title(manga).delete()
        hidden(manga).delete()
    }

    /** The chapter settings' "Set as default" for the display, as [SeriesSettingStore.changeDefault] does it. */
    suspend fun setAsDefault(manga: Manga, applyToExisting: Boolean) {
        val oldDefault = ChapterLanguageDisplay.of(defaultDisplay.get())
        val newDefault = display(manga)
        seriesSettings.changeDefault(
            manga,
            SeriesSettings.CHAPTER_LANGUAGE_DISPLAY,
            applyToExisting,
            pins = listOfNotNull(oldDefault.value.takeIf { oldDefault != newDefault }?.let(::Pin)),
            following = newDefault.value,
            commitDefault = { preferences.edit().putString(DEFAULT_KEY, newDefault.value).commit() },
            restoreDefault = { defaultDisplay.set(oldDefault.value) },
        )
    }

    companion object {
        const val DEFAULT_KEY = "pref_neiro_chapter_language_display"

        /** For Mihon code without a context (chapter filters, the series view model). */
        val instance: ChapterLanguagePreferences by lazy {
            Injekt.get<Application>().metroGraph<ChapterLanguageGraph>().chapterLanguagePreferences
        }
    }
}

@ContributesTo(AppScope::class)
interface ChapterLanguageGraph {
    val chapterLanguagePreferences: ChapterLanguagePreferences
}
