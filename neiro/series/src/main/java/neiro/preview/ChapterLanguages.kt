package neiro.preview

import androidx.compose.runtime.Immutable
import tachiyomi.domain.chapter.model.Chapter
import java.util.Locale

val LANGUAGE_TAG = Regex("[A-Za-z]{2,3}(-[A-Za-z0-9]{1,8})*")

/** Tags that name no single language. */
val NO_LANGUAGE = setOf("all", "mul", "und", "other", "zxx")

/** [value] trimmed when it is a tag that names one language (not "all" or "und"), else null. */
fun languageTag(value: String?): String? {
    // Nearly all are like "en", and every chapter of a series is asked for its own
    if (value != null && value.length == 2 && value.all { it in 'a'..'z' }) return value
    return value?.trim()?.takeIf { LANGUAGE_TAG.matches(it) && it.lowercase() !in NO_LANGUAGE }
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
fun languageCode(tag: String): String = tag.uppercase(Locale.ROOT).replace('_', '-')

/** [tag] compared without case or separator: `es-419` for `ES_419`. */
fun languageKey(tag: String): String = tag.lowercase(Locale.ROOT).replace('_', '-')

/** A chapter's language: its [key] ([languageKey]) and the [tag] as a chapter gives it. */
@Immutable
data class ChapterLanguage(val key: String, val tag: String)

/** The language filter of a title's chapters, by the languages it hides. */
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

    /** [items] without the chapters of the [hidden] languages; [keepId] (a chapter being opened) stays. */
    fun <T> shown(items: List<T>, hidden: Set<String>, keepId: Long?, chapterOf: (T) -> Chapter): List<T> {
        if (hidden.isEmpty()) return items
        return items.filter { item -> chapterOf(item).let { it.id == keepId || !hides(it, hidden) } }
    }
}
