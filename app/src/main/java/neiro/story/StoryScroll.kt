package neiro.story

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import eu.kanade.presentation.util.formatChapterNumber
import eu.kanade.tachiyomi.ui.manga.ChapterList
import neiro.look.localDigits
import neiro.preview.knownNumber
import neiro.scroll.ScrollLabels

/** What the series page says on its scroller: the chapter's number, and where reading goes on. */
@Composable
fun storyLabels(story: Story): ScrollLabels {
    val list = story.list
    val view = story.view
    return remember(list, view) {
        val rows by lazy(LazyThreadSafetyMode.NONE) { chapterLabels(list) }
        val here = list.placeIndex()
        ScrollLabels(place = { here?.let { view.chaptersAt + it } }) { rows[it] }
    }
}

/** Where the chapter reading goes on with is among those listed; null when it isn't. */
internal fun StoryList.placeIndex(): Int? =
    items.indexOfFirst { it is ChapterList.Item && it.id == here }.takeIf { here != null && it >= 0 }

/** The number of each row of [list] as it writes it, by the row's key; without one its name. */
internal fun chapterLabels(list: StoryList): Map<Any, String> = buildMap {
    var next: String? = null
    list.items.asReversed().forEach { item ->
        val (key, label) = when (item) {
            is ChapterList.Item ->
                "chapter-${item.id}" to (knownNumber(item.chapter.number)?.localDigits() ?: item.chapter.name.trim())
            is ChapterList.MissingCount -> "missing-count-${item.id}" to (numberOf(list.at(item)) ?: next)
        }
        if (label != null) put(key, label)
        next = label
    }
    (numberOf(list.lead) ?: next)?.let { put("story-lead", it) }
}

/** The number the first of [lines] starts with. */
private fun numberOf(lines: List<StoryLine>): String? = when (val line = lines.firstOrNull()) {
    is StoryLine.Missing -> line.first?.toString()?.localDigits()
    is StoryLine.Hidden -> formatChapterNumber(line.chapters.first().chapterNumber)
    is StoryLine.Volume, null -> null
}
