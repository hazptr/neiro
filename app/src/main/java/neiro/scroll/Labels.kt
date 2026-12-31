package neiro.scroll

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.tachiyomi.util.lang.toRelativeString
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext
import mihon.app.di.appGraph
import neiro.look.appLocale
import java.text.Collator
import java.text.Normalizer
import java.util.Locale

// What the lists say on their scrollers. Each looks its rows up once, when a finger first holds the thumb

/** What [text] says of each row, by the rows [build] looks up. */
internal fun <T> rowLabels(build: () -> Map<Any, T>, text: (T) -> String?): ScrollLabels {
    val rows by lazy(LazyThreadSafetyMode.NONE, build)
    return ScrollLabels { key -> rows[key]?.let(text) }
}

/** A day as the lists' headings write it. */
@Composable
internal fun rememberDayText(): (LocalDate) -> String {
    val context = LocalContext.current
    val locale = appLocale()
    return remember(context, locale) {
        val preferences = context.appGraph.uiPreferences
        val isRelative = preferences.relativeTime.get()
        val format = UiPreferences.dateFormat(preferences.dateFormat.get(), locale)
        ({ day -> day.toRelativeString(context, isRelative, format, TimeZoneContext.System.currentTimeZone()) })
    }
}

/** A part of a list under its [title]; [rows] are the keys and names of what is in it, by name. */
internal class ListSection(val key: Any, val title: String, val rows: List<Pair<Any, String>>)

@Composable
internal fun rememberSectionLabels(vararg keys: Any?, sections: () -> List<ListSection>): ScrollLabels {
    val locale = appLocale()
    return remember(locale, *keys) { rowLabels({ sectionLabels(sections(), locale) }) { it } }
}

/** The first letter of each name, "A", with its section where there are several, "A · English". */
internal fun sectionLabels(sections: List<ListSection>, locale: Locale): Map<Any, String> = buildMap {
    val letters = Letters(locale)
    sections.forEach { section ->
        put(section.key, section.title)
        section.rows.forEach { (key, name) ->
            val letter = letters.first(name)
            put(key, listOfNotNull(letter, section.title.takeIf { sections.size > 1 }).joinToString(" · "))
        }
    }
}

/** The letters names are found under, in a language. */
internal class Letters(locale: Locale) {
    private val collator = Collator.getInstance(locale).apply {
        strength = Collator.PRIMARY
        decomposition = Collator.CANONICAL_DECOMPOSITION
    }

    /** "É" goes with "E" where the language sorts it there; anything but a letter is "#". */
    fun first(name: String): String? {
        val start = name.trimStart().ifEmpty { return null }.codePointAt(0)
        if (!Character.isLetter(start)) return "#"
        val letter = String(Character.toChars(Character.toUpperCase(start)))
        val plain = Normalizer.normalize(letter, Normalizer.Form.NFD).take(1)
        return if (plain != letter && plain[0] in 'A'..'Z' && collator.compare(plain, letter) == 0) plain else letter
    }
}
