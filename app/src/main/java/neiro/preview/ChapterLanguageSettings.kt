package neiro.preview

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.preference.PreferenceManager
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import mihon.core.metro.metroGraph
import neiro.series.SeriesKey
import neiro.series.SeriesSettings
import neiro.series.SeriesSettingsImport
import neiro.series.setChoiceAsDefault
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.core.common.preference.Preference
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.Locale

/**
 * How a title's chapter rows name their language ([ChapterLanguageDisplay]), and the languages whose chapters it
 * hides. The display is the title's own choice, else the default (Name), kept and set as default the way
 * [neiro.thumbnails.ChapterThumbnailPreferences] keeps the thumbnails choice. The hidden languages are the title's
 * alone. Both are [SeriesSettings]; the default is an app preference.
 */
@SingleIn(AppScope::class)
class ChapterLanguagePreferences internal constructor(
    private val preferences: SharedPreferences,
    private val seriesSettings: SeriesSettings,
) {

    /** The app preferences Mihon's preference store reads, so its preferences hear of a [SharedPreferences] commit. */
    @Inject
    constructor(context: Context, seriesSettings: SeriesSettings) : this(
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
        encode = { it.ifEmpty { null }?.let(SeriesSettingsImport::encodeSet) },
        decode = SeriesSettingsImport::decodeSet,
    )

    fun display(manga: Manga): ChapterLanguageDisplay =
        ChapterLanguageDisplay.of(title(manga).get(), defaultDisplay.get())

    fun displayChanges(manga: Manga): Flow<ChapterLanguageDisplay> =
        combine(title(manga).changes(), defaultDisplay.changes()) { choice, default ->
            ChapterLanguageDisplay.of(choice, default)
        }

    /** The Display tab's choice. A choice equal to the default is not kept, so the title follows it. */
    fun setDisplay(manga: Manga, display: ChapterLanguageDisplay) {
        title(manga).set(ChapterLanguageDisplay.choiceFor(display, ChapterLanguageDisplay.of(defaultDisplay.get())))
    }

    /** The chapter settings' Reset: the title follows the default display and hides no language. */
    fun reset(manga: Manga) {
        title(manga).delete()
        hidden(manga).delete()
    }

    /** The chapter settings' "Set as default" for the display, as [setChoiceAsDefault] does it. */
    suspend fun setAsDefault(manga: Manga, applyToExisting: Boolean) {
        val oldDefault = ChapterLanguageDisplay.of(defaultDisplay.get())
        val newDefault = display(manga)
        seriesSettings.setChoiceAsDefault(
            manga,
            SeriesSettings.CHAPTER_LANGUAGE_DISPLAY,
            applyToExisting,
            pin = oldDefault.value.takeIf { oldDefault != newDefault },
            newDefault = newDefault.value,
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

/** How a chapter row names its language. */
enum class ChapterLanguageDisplay(val value: String) {
    /** "Spanish", in the app's language. */
    NAME("name"),

    /** "ES-419". */
    CODE("code"),

    /** No language. */
    HIDDEN("hidden"),
    ;

    /** The row's label for the language [tag]; [name] names it. Null when hidden. */
    fun label(tag: String, name: (String) -> String): String? = when (this) {
        NAME -> name(tag)
        CODE -> languageCode(tag)
        HIDDEN -> null
    }

    companion object {
        /** The display stored as [value]; an unknown value reads as Name. */
        fun of(value: String): ChapterLanguageDisplay = entries.firstOrNull { it.value == value } ?: NAME

        /** The title's [choice], else [default]. */
        fun of(choice: String, default: String): ChapterLanguageDisplay =
            entries.firstOrNull { it.value == choice } ?: of(default)

        /** The title's choice to keep for [display]: empty when it is the [default]. */
        fun choiceFor(display: ChapterLanguageDisplay, default: ChapterLanguageDisplay): String =
            if (display == default) "" else display.value
    }
}

/** [tag] as a code: `ES-419` for `es_419`. */
internal fun languageCode(tag: String): String = tag.uppercase(Locale.ROOT).replace('_', '-')

/** [tag] compared without case or separator: `es-419` for `ES_419`. */
internal fun languageKey(tag: String): String = tag.lowercase(Locale.ROOT).replace('_', '-')

/** A chapter's language: its [key] ([languageKey]) and the [tag] as a chapter gives it. */
data class ChapterLanguage(val key: String, val tag: String)

/** The language filter of a title's chapters, by [ChapterLanguagePreferences.hidden]. */
object ChapterLanguageFilter {

    /** The real languages ([languageTag]) of [chapters], in their order, each once. */
    fun languages(chapters: List<Chapter>): List<ChapterLanguage> = chapters
        .mapNotNull { chapter -> languageTag(chapter.language)?.let { ChapterLanguage(languageKey(it), it) } }
        .distinctBy { it.key }

    /**
     * Whether the sheet offers the filter: the chapters come in more than one language, or the title hides the
     * language of some (so the filter can be undone when that is the only one left).
     */
    fun offered(languages: List<ChapterLanguage>, hidden: Set<String>): Boolean =
        languages.size > 1 || languages.any { it.key in hidden }

    /**
     * The filter's rows: each language's name by [name], with its code ([languageCode]) where names collide, sorted by
     * label.
     */
    fun labels(languages: List<ChapterLanguage>, name: (String) -> String): List<Pair<ChapterLanguage, String>> {
        val names = languages.associateWith { name(it.tag) }
        val counts = names.values.groupingBy { it }.eachCount()
        return names
            .map { (language, label) ->
                language to if (counts.getValue(label) > 1) "$label (${languageCode(language.tag)})" else label
            }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.second })
    }

    /** Whether [chapter] is hidden by [hidden]; a chapter without a real language never is. */
    fun hides(chapter: Chapter, hidden: Set<String>): Boolean =
        hidden.isNotEmpty() && languageTag(chapter.language)?.let(::languageKey) in hidden

    /** [items] without the chapters of [manga]'s hidden languages; [keepId] (a chapter being opened) stays. */
    fun <T> apply(items: List<T>, manga: Manga, keepId: Long? = null, chapterOf: (T) -> Chapter): List<T> =
        shown(items, ChapterLanguagePreferences.instance.hidden(manga).get(), keepId, chapterOf)

    /** [items] without the chapters of the [hidden] languages; [keepId] stays. */
    internal fun <T> shown(items: List<T>, hidden: Set<String>, keepId: Long?, chapterOf: (T) -> Chapter): List<T> {
        if (hidden.isEmpty()) return items
        return items.filter { item -> chapterOf(item).let { it.id == keepId || !hides(it, hidden) } }
    }

    /** Whether [manga]'s hidden languages hide any of [items], so the series screen marks its filter active. */
    fun <T> active(items: List<T>, manga: Manga, chapterOf: (T) -> Chapter): Boolean {
        val hidden = ChapterLanguagePreferences.instance.hidden(manga).get()
        return hidden.isNotEmpty() && items.any { hides(chapterOf(it), hidden) }
    }
}

/** How [manga]'s chapter rows name their language, following its choice and the default. */
@Composable
fun rememberChapterLanguageDisplay(manga: Manga): ChapterLanguageDisplay {
    val context = LocalContext.current
    val preferences = remember { context.metroGraph<ChapterLanguageGraph>().chapterLanguagePreferences }
    val key = SeriesKey.of(manga)
    val flow = remember(key) { preferences.displayChanges(manga) }
    val initial = remember(key) { preferences.display(manga) }
    return flow.collectAsState(initial).value
}
