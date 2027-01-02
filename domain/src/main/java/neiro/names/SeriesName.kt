package neiro.names

import neiro.details.sourceTitle
import neiro.filters.normalizeForSearch
import neiro.preview.shownAltTitles
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaTracker
import java.lang.Character.UnicodeScript
import java.text.Normalizer

/** Finds and compares series by any of their names. */
object SeriesName {

    /**
     * What [title] and the same series' title on another source have in common: no case, accents, punctuation, spaces or
     * notes on the edition ("(Official)", "[Color]"). Numbers and season words stay, so sequels stay apart.
     */
    fun key(title: String): String = words(title).joinToString("").ifEmpty { title }

    /** [title] as it is written, without notes on the edition. */
    fun withoutEdition(title: String): String =
        title.replace(EDITION, " ").split(' ').filter { it.isNotEmpty() }.joinToString(" ").ifEmpty { title }

    /**
     * Whether [title] is a spin-off, sequel or fan comic of the series [name]: it has the whole name in it. A name of
     * one word counts only at the start; elsewhere it may be just a word.
     */
    fun isNamedAfter(title: String, name: String): Boolean {
        val wanted = words(name)
        val windows = words(title).windowed(wanted.size.coerceAtLeast(1))
        return if (wanted.size == 1) windows.firstOrNull() == wanted else wanted in windows
    }

    /**
     * The title of [manga], the source's where the user gave it another, then its other names, those in the title's
     * letters first; each once.
     */
    fun all(manga: Manga): List<String> {
        val script = script(manga.title)
        return (
            listOf(manga.title, manga.sourceTitle) + manga.shownAltTitles.sortedBy {
                script(it) != script
            }
            ).distinctBy(::key)
    }

    /** Whether one of the names of [manga] besides its title has [text] in it. */
    fun hasOther(manga: Manga, text: String): Boolean =
        manga.altTitles.isNotEmpty() && manga.altTitles.any { it.contains(text, ignoreCase = true) }

    /** What another entry of the same series shares at least one of: a name ([key]), or its id on a tracker. */
    fun keys(title: String, others: List<String>, trackers: Map<MangaTracker, String>): Set<String> {
        val keys = LinkedHashSet<String>()
        keys += key(title)
        others.forEach { if (it.isNotBlank()) keys += key(it) }
        trackers.forEach { (tracker, id) -> if (id.isNotBlank()) keys += trackerKey(tracker, id) }
        return keys
    }

    /** The key of what has [id] on [tracker]. */
    fun trackerKey(tracker: MangaTracker, id: String): String = "${tracker.key}:${id.trim().lowercase()}"

    fun keys(manga: Manga): Set<String> = keys(manga.title, manga.altTitles, manga.trackers)

    /** [items] with those together that share one of their [keys], also by way of another; in the order they come. */
    fun <T> groupSame(items: List<T>, keys: (T) -> Set<String>): List<List<T>> {
        class Group(val items: MutableList<IndexedValue<T>> = ArrayList(), val keys: MutableSet<String> = HashSet())

        val groups = ArrayList<Group>()
        val byKey = HashMap<String, Group>()
        items.withIndex().forEach { item ->
            val own = keys(item.value)
            val same = own.mapNotNull(byKey::get).distinct()
            val group = same.minByOrNull(groups::indexOf) ?: Group().also { groups += it }
            same.filter { it !== group }.forEach {
                group.items += it.items
                group.keys += it.keys
                groups -= it
            }
            group.items += item
            group.keys += own
            group.keys.forEach { byKey[it] = group }
        }
        return groups.map { group -> group.items.sortedBy { it.index }.map { it.value } }
    }

    private fun script(text: String): UnicodeScript? =
        text.firstOrNull(Char::isLetter)?.let { UnicodeScript.of(it.code) }

    private fun words(title: String): List<String> = Normalizer.normalize(title, Normalizer.Form.NFKC)
        .normalizeForSearch()
        .replace(EDITION, " ")
        .replace(APOSTROPHE, "")
        .replace('×', 'x')
        .split(NOT_A_LETTER)
        .filter { it.isNotEmpty() }

    private val EDITION =
        Regex(
            """[(\[](?:(?:official|fully?|digital|colou?r(?:ed)?|comics?|version|edition)\s*)+[)\]]""",
            RegexOption.IGNORE_CASE,
        )
    private val APOSTROPHE = Regex("""['’‘`]""")
    private val NOT_A_LETTER = Regex("""[^\p{L}\p{M}\p{N}]+""")
}
