package neiro.history

import androidx.compose.runtime.Immutable
import dev.icerock.moko.resources.StringResource
import eu.kanade.presentation.history.HistoryUiModel
import tachiyomi.core.common.preference.TriState
import tachiyomi.i18n.MR

/** A word under Find's field; a second tap turns it into its [opposite]. */
enum class FindWord(private val word: StringResource, private val opposite: StringResource) {
    NOT_IN_LIBRARY(MR.strings.neiro_explorer_not_in_library, MR.strings.in_library),
    UNREAD(MR.strings.action_filter_unread, MR.strings.neiro_story_up_to_date),
    DOWNLOADED(MR.strings.label_downloaded, MR.strings.neiro_history_not_downloaded),
    ;

    fun label(state: TriState): StringResource = if (state == TriState.ENABLED_NOT) opposite else word
}

/** What Find is asked for: a title with [query] in it, and the [words] that are on. */
@Immutable
data class Asked(val query: String = "", val words: Map<FindWord, TriState> = emptyMap()) {

    fun state(word: FindWord): TriState = words[word] ?: TriState.DISABLED

    fun tap(word: FindWord): Asked {
        val next = state(word).next()
        return copy(words = if (next == TriState.DISABLED) words - word else words + (word to next))
    }

    /** Those of [read] asked for, in their order. [unread] and [downloaded] are series by their ids. */
    fun find(read: List<HistoryUiModel.Item>, unread: Set<Long>, downloaded: Set<Long>): Found {
        val text = query.trim()
        val named = read.filter { row ->
            row.item.title.contains(text, ignoreCase = true) || row.item.sourceTitle.contains(text, ignoreCase = true)
        }
        val shown = named.filter { row ->
            words.all { (word, state) ->
                val series = row.item
                val holds = when (word) {
                    FindWord.NOT_IN_LIBRARY -> !series.coverData.isMangaFavorite
                    FindWord.UNREAD -> series.mangaId in unread
                    FindWord.DOWNLOADED -> series.mangaId in downloaded
                }
                holds == (state == TriState.ENABLED_IS)
            }
        }
        return Found(this, shown, hidden = named.size - shown.size, isAnythingRead = read.isNotEmpty())
    }
}

/** What Find has for [asked]; its words leave [hidden] more out. */
@Immutable
data class Found(val asked: Asked, val shown: List<HistoryUiModel.Item>, val hidden: Int, val isAnythingRead: Boolean)
