package neiro.downloads

import neiro.uploads.ChapterUploads
import tachiyomi.domain.chapter.model.Chapter
import kotlin.math.abs

/**
 * The decisions of a chapter refresh about the chapters the source no longer lists that need no files or database.
 * Pure, so they are tested apart from both.
 */
internal object NotOnSourcePlan {

    /**
     * Each downloaded removed chapter paired with its re-upload: the one added chapter with the same number, volume,
     * language and groups and the same name (see [sameName]), when that chapter is also the only removed one it would
     * pair with. Anything else (no number, a renamed or placeholder chapter, several candidates on either side) stays
     * unpaired.
     */
    fun reuploads(downloaded: List<Chapter>, added: List<Chapter>): Map<Chapter, Chapter> {
        if (downloaded.isEmpty() || added.isEmpty()) return emptyMap()
        val addedByKey = added.filter { it.isRecognizedNumber }.groupBy(::key)
        val downloadedByKey = downloaded.filter { it.isRecognizedNumber }.groupBy(::key)
        return buildMap {
            for ((key, olds) in downloadedByKey) {
                val news = addedByKey[key] ?: continue
                val old = olds.singleOrNull() ?: continue
                val new = news.singleOrNull() ?: continue
                if (sameName(old.name, new.name)) put(old, new)
            }
        }
    }

    /** Whether [new] is [old] again as [reuploads] pairs them, leaving the candidates on either side aside. */
    fun sameChapter(old: Chapter, new: Chapter): Boolean =
        old.isRecognizedNumber && new.isRecognizedNumber && key(old) == key(new) && sameName(old.name, new.name)

    /**
     * Whether two chapter names say the same once the chapter and volume words, punctuation, case and leading zeros
     * are set aside: "Chapter 012: Home" and "Ch. 12 - home" do, "Ch. 12 (removed)" and "Chapter 12" don't.
     */
    fun sameName(a: String, b: String): Boolean = nameWords(a) == nameWords(b)

    private fun nameWords(name: String): List<String> {
        val text = VOLUME.replace(name.lowercase(), " ").let { CHAPTER_WORD.replace(it, " ") }
        return WORD.findAll(text).map { match ->
            val word = match.value
            if (word.first().isDigit()) word.toBigDecimal().stripTrailingZeros().toPlainString() else word
        }.toList()
    }

    private const val CHAPTER_WORDS = "chapter|chap|ch|episode|ep|cap|capítulo|capitulo|chapitre|kapitel|bölüm|глава"
    private val CHAPTER_WORD = Regex("(?<!\\p{L})(?:$CHAPTER_WORDS)(?!\\p{L})")
    private val VOLUME = Regex("(?<!\\p{L})(?:volume|vol|tome|tomo|том)\\.?\\s*\\d+(?:\\.\\d+)?")
    private val WORD = Regex("\\p{L}+|\\d+(?:\\.\\d+)?")

    /**
     * The renames that may go ahead: [newNames] maps each pair's old chapter to the folder name its download would get,
     * and a name that two pairs would take or that [existing] (the series folder's entries, any case) already has drops
     * the pair, so a rename never lands on another download.
     */
    fun withoutCollisions(newNames: Map<Chapter, String>, existing: Set<String>): Set<Chapter> {
        val taken = newNames.values.groupingBy { it.lowercase() }.eachCount()
        val existingLower = existing.mapTo(HashSet()) { it.lowercase() }
        return newNames.filter { (_, name) ->
            taken.getValue(name.lowercase()) == 1 &&
                name.lowercase() !in existingLower
        }
            .keys
    }

    /**
     * The source order a kept chapter takes: that of the listed chapter nearest to it by number (same volume when any
     * listed chapter shares it), so it sits next to that chapter; ties within an order are settled by number. Null
     * when it has no number or nothing listed has one.
     */
    fun keptOrder(kept: Chapter, listed: List<Chapter>): Long? {
        if (!kept.isRecognizedNumber) return null
        val numbered = listed.filter { it.isRecognizedNumber }
        val volume = volumeOf(kept)
        val candidates = numbered.filter { volumeOf(it) == volume }.ifEmpty { numbered }
        return candidates
            .minWithOrNull(compareBy({ abs(it.chapterNumber - kept.chapterNumber) }, { it.sourceOrder }))
            ?.sourceOrder
    }

    /**
     * The source order of a kept chapter [keptOrder] can't place: it stays under the listed chapter right above it.
     * [orders] holds each listed chapter's order before and after this refresh; the kept row was under the one whose
     * old order is [order] or the nearest above it (lower), and takes that chapter's new order, so it moves along when
     * new chapters come. With nothing above, it takes the order right above the one below it (-1 at the very top), so
     * it stays above that chapter and under any newer one. Null when nothing is listed.
     */
    fun anchoredOrder(order: Long, orders: List<Pair<Long, Long>>): Long? {
        val above = orders.filter { (old, _) -> old <= order }.maxByOrNull { (old, _) -> old }
        if (above != null) return above.second
        return orders.minByOrNull { (old, _) -> old }?.let { (_, new) -> new - 1 }
    }

    private data class Key(val number: Double, val volume: String?, val language: String?, val groups: Set<String>)

    private fun volumeOf(chapter: Chapter) = chapter.volume?.trim()?.takeUnless { it.isEmpty() || it == Chapter.NAN }

    private fun key(chapter: Chapter) = Key(
        number = chapter.chapterNumber,
        volume = volumeOf(chapter),
        language = chapter.language?.lowercase(),
        groups = ChapterUploads.groupsOf(chapter).mapNotNullTo(HashSet()) { group ->
            group.trim().lowercase().takeIf(String::isNotEmpty)
        },
    )
}
