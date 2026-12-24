package neiro.downloads

import neiro.preview.NO_LANGUAGE
import neiro.uploads.ChapterUploads
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.toChapterNumber

/**
 * What makes two chapter rows the same chapter, for every place that moves a download onto another row without asking:
 * a migration's exact matches and a chapter refresh's re-uploads. Pure.
 *
 * Exactly the same chapter ([same]): both numbered with the same number, the same volume or none on both sides
 * ([sameVolume]), the same language where both name one, the same groups (a joint credit as a whole, in any order and case), and the same name once chapter and
 * volume words, punctuation, case and leading zeros are set aside ([sameName]). Pairs ([pairs]) only when neither side
 * has another candidate.
 */
object ChapterIdentity {

    /** Whether [a] and [b] are the same chapter, [aLanguage] and [bLanguage] being their sources' languages. */
    fun same(a: Chapter, b: Chapter, aLanguage: String? = null, bLanguage: String? = null): Boolean =
        a.isRecognizedNumber && b.isRecognizedNumber && a.chapterNumber == b.chapterNumber &&
            sameVolume(a, b) && sameLanguage(a, b, aLanguage, bLanguage) && sameGroups(a, b) &&
            sameName(a.name, b.name)

    /**
     * Each of [olds] paired with the one of [candidates] that is the same chapter ([same]), when it is the only one and
     * no other of [olds] is the same chapter as it. [oldLanguage] and [newLanguage]: the two sides' sources' languages.
     */
    fun pairs(
        olds: List<Chapter>,
        candidates: List<Chapter>,
        oldLanguage: String? = null,
        newLanguage: String? = null,
    ): Map<Chapter, Chapter> {
        if (olds.isEmpty() || candidates.isEmpty()) return emptyMap()
        val byNumber = candidates.filter { it.isRecognizedNumber }.groupBy { it.chapterNumber }
        val found = olds.filter { it.isRecognizedNumber }.associateWith { old ->
            byNumber[old.chapterNumber].orEmpty().filter { same(old, it, oldLanguage, newLanguage) }
        }
        val claims = found.values.flatten().groupingBy { it }.eachCount()
        return buildMap {
            found.forEach { (old, news) ->
                val new = news.singleOrNull() ?: return@forEach
                if (claims[new] == 1) put(old, new)
            }
        }
    }

    /**
     * Whether two chapter names say the same once the chapter word before the number, the volume, punctuation, case
     * and leading zeros are set aside: "Chapter 012: Home" and "Ch. 12 - home" do, "Ch. 12 (removed)" and "Chapter 12"
     * don't, nor do "Side Story: Beach" and "Side Story: Beach Episode".
     */
    fun sameName(a: String, b: String): Boolean = nameWords(a) == nameWords(b)

    /** [name]'s words as [sameName] compares them. */
    fun nameWords(name: String): List<String> {
        val text = VOLUME.replace(name.lowercase(), " ").let { CHAPTER_WORD.replace(it, " ") }
        return WORD.findAll(text).map { match ->
            val word = match.value
            if (word.first().isDigit()) word.toBigDecimal().stripTrailingZeros().toPlainString() else word
        }.toList()
    }

    private const val CHAPTER_WORDS = "chapter|chap|ch|episode|ep|cap|capítulo|capitulo|chapitre|kapitel|bölüm|глава"

    /** A chapter word before its number: "Ch. 12", "Episode 3"; "Bonus Chapter", "Beach Episode" keep theirs. */
    private val CHAPTER_WORD = Regex("(?<!\\p{L})(?:$CHAPTER_WORDS)\\.?\\s*(?=\\d)")
    private val VOLUME = Regex("(?<!\\p{L})(?:volume|vol|tome|tomo|том)\\.?\\s*\\d+(?:\\.\\d+)?")
    private val WORD = Regex("\\p{L}+|\\d+(?:\\.\\d+)?")

    /** "Vol. 2", "Volume 02": a volume in a chapter's name. Group: the number. */
    private val volumeInName = Regex("\\b(?:vol|volume)\\.?\\s*(\\d+(?:\\.\\d+)?)\\b", RegexOption.IGNORE_CASE)

    /** [chapter]'s volume, from its volume or else its name, numbers written one way; null when it names none. */
    fun volumeOf(chapter: Chapter): String? {
        val volume = chapter.volume?.trim()?.takeIf { it.isNotEmpty() && !it.equals(Chapter.NAN, ignoreCase = true) }
            ?: chapter.name.takeIf { it.contains("vol", ignoreCase = true) }
                ?.let(volumeInName::find)?.groupValues?.get(1)
            ?: return null
        val number = volume.lowercase().toChapterNumber()
        return if (number >= 0) formatNumber(number) else volume.lowercase()
    }

    /**
     * The same volume, or none on both sides: a volume on one side only is another chapter, as a source numbering per
     * volume ("Vol. 2 Ch. 1") and one numbering straight through ("Ch. 1") mean different chapters by one number.
     */
    fun sameVolume(a: Chapter, b: Chapter): Boolean = volumeOf(a) == volumeOf(b)

    private fun normalizedLanguage(language: String?): String? =
        language?.trim()?.lowercase()?.replace('_', '-')?.takeIf { it.isNotEmpty() && it !in NO_LANGUAGE }

    /**
     * [chapter]'s language: its group's language tag ("[es] Alpha"; the app fills a chapter's own language from its
     * series, so the tag says more), else its own, else its source's ([fallback]).
     */
    fun languageOf(chapter: Chapter, fallback: String?): String? =
        groupKeys(chapter).firstNotNullOfOrNull { languageTag.find(it)?.groupValues?.get(1) }?.let(::normalizedLanguage)
            ?: normalizedLanguage(chapter.language)
            ?: normalizedLanguage(fallback)

    /** Equal where both name a language, [aLanguage] and [bLanguage] standing in for a chapter that names none. */
    fun sameLanguage(a: Chapter, b: Chapter, aLanguage: String?, bLanguage: String?): Boolean {
        val first = languageOf(a, aLanguage) ?: return true
        val second = languageOf(b, bLanguage) ?: return true
        return first == second
    }

    /** [chapter]'s groups, each normalised, blanks left out (a joint credit is each of its groups). */
    fun groupKeys(chapter: Chapter): Set<String> =
        ChapterUploads.groupsOf(chapter).map(ChapterUploads::normalized).filter { it.isNotEmpty() }.toSet()

    /** The same groups as a whole, each told apart as [sameGroupKey] does; none on both sides is the same. */
    fun sameGroups(a: Chapter, b: Chapter): Boolean {
        val first = groupKeys(a)
        val second = groupKeys(b)
        return first.size == second.size &&
            first.all { key -> second.any { sameGroupKey(key, it) } } &&
            second.all { key -> first.any { sameGroupKey(it, key) } }
    }

    /**
     * Same group keys, or the same group where only one side carries a leading language tag ("[en] Alpha" and
     * "Alpha"). Two different tags ("[en] Alpha", "[es] Alpha") are different groups.
     */
    fun sameGroupKey(a: String, b: String): Boolean {
        if (a == b) return true
        val aTag = languageTag.find(a)
        val bTag = languageTag.find(b)
        if ((aTag == null) == (bTag == null)) return false
        val aRest = aTag?.groupValues?.get(2) ?: a
        val bRest = bTag?.groupValues?.get(2) ?: b
        return aRest == bRest
    }

    /** "[en] ", "[pt-br] ", "[es-419] ": a bracketed language code before a group name. Groups: the code, the name. */
    private val languageTag = Regex("^\\[([a-z]{2}(?:[-_](?:[a-z]{2}|[0-9]{3}))?)]\\s*(\\S.*)$")

    /** [number] as a chapter list writes it: "7", "40.5". */
    private fun formatNumber(number: Double): String =
        if (number % 1.0 == 0.0) {
            number.toLong().toString()
        } else {
            number.toBigDecimal().stripTrailingZeros().toPlainString()
        }
}
