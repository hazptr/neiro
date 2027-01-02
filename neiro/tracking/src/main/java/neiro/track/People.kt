package neiro.track

import neiro.names.SeriesName
import java.text.Normalizer

/** Who made a series, as sites credit them. */
object People {

    /** Who [credits] name, each written the same whatever the order of the names and the spelling of long vowels. */
    fun of(credits: List<String>): Set<String> =
        credits.flatMap { it.split(BETWEEN) }.mapNotNullTo(HashSet()) { person ->
            person.split(' ', '-', '.').map { SeriesName.key(it).replace(LONG_VOWEL, "$1") }
                .filter { it.isNotBlank() }
                .sorted()
                .joinToString("")
                .ifEmpty { null }
        }

    /**
     * Whether [one] and [other] name other people: not as much as a word of a name is the same. Most that seem others
     * only are written differently.
     */
    fun areOthers(one: List<String>, other: List<String>): Boolean {
        val (its, theirs) = words(one) to words(other)
        return its.isNotEmpty() && theirs.isNotEmpty() && its.none { it in theirs } && of(one).none { it in of(other) }
    }

    private fun words(credits: List<String>): Set<String> = credits.flatMap { credit ->
        Normalizer.normalize(credit.lowercase(), Normalizer.Form.NFD).replace(ACCENT, "").split(NOT_IN_A_NAME)
    }.filter { it.length >= 3 || it.firstOrNull()?.let { first -> first >= EASTERN } == true }
        .mapTo(HashSet()) { it.replace(LONG_VOWEL, "$1") }
        .apply { removeAll(NOBODY) }

    private val BETWEEN = Regex("""[,;/&、，]""")
    private val LONG_VOWEL = Regex("""([ou])[ou]""")
    private val ACCENT = Regex("""\p{M}""")
    private val NOT_IN_A_NAME = Regex("""[^a-z0-9\u0080-\uffff]+""")

    /** From here on one letter may be a name. */
    private const val EASTERN = '\u2e81'

    /** What stands where a name should, or beside one. */
    private val NOBODY = setOf(
        "team", "studio", "redice", "art", "story", "updating", "unknown", "various", "author", "artist", "manga",
        "comics", "webtoon", "none", "and",
    )
}
