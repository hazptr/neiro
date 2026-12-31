package neiro.preview

import androidx.compose.runtime.Immutable
import eu.kanade.tachiyomi.ui.manga.ChapterList
import neiro.downloads.KeptRow

/**
 * The languages of a series' chapters, from its source's chapters (its kept rows when it has no others): each row
 * shows its language when those come in more than one, and a kept row also when its own is none of them.
 */
@Immutable
internal class ChapterLanguages private constructor(private val listed: Set<String>) {
    private val mixed = listed.size > 1

    /** Whether a row in language [tag] shows it; [kept]: the row is a kept row. */
    fun shows(tag: String, kept: Boolean): Boolean = mixed || (kept && languageKey(tag) !in listed)

    companion object {
        fun of(chapters: List<ChapterList>, kept: Map<String, KeptRow>): ChapterLanguages {
            val items = chapters.mapNotNull { (it as? ChapterList.Item)?.chapter }
            val listed = items.filter { it.url !in kept }.ifEmpty { items }
            return ChapterLanguages(listed.mapNotNullTo(HashSet()) { languageTag(it.language)?.let(::languageKey) })
        }
    }
}
