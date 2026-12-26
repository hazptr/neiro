package neiro.reader

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.combinedClickable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.launch
import neiro.chapters.ChapterPicker
import neiro.gestures.Gesture
import neiro.uploads.ReaderUploads
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.presentation.core.i18n.stringResource

/** What the reader's title does: a tap [onClick], holding it the list of the chapters. */
@Composable
fun titleTouch(onClick: () -> Unit): Modifier {
    val activity = LocalActivity.current as? ReaderActivity
    var open by remember { mutableStateOf(emptyList<Chapter>()) }
    if (activity != null && open.isNotEmpty()) {
        val current = remember(open) { activity.viewModel.state.value.currentChapter?.chapter?.id }
        ChapterPicker(
            chapters = open,
            selected = current,
            onDismiss = { open = emptyList() },
            onPick = { chapter ->
                open = emptyList()
                if (chapter.id != current) goTo(activity, chapter)
            },
            reading = true,
        )
    }
    return Modifier.combinedClickable(
        onClickLabel = stringResource(Gesture.READER_TITLE_TAP.does),
        onLongClickLabel = stringResource(Gesture.READER_TITLE.does),
        onLongClick = { open = activity?.viewModel?.chapters.orEmpty() },
        onClick = onClick,
    )
}

/** Opens [chapter] where it was left, a read one at its start, as next and previous do. */
private fun goTo(activity: ReaderActivity, chapter: Chapter) {
    activity.lifecycleScope.launch {
        val left = if (chapter.read) 0 else chapter.lastPageRead
        val error = activity.viewModel.openChapter(chapter.id) { count ->
            ReaderUploads.landing(page = 0, pages = 0, count = count, own = left)
        }
        if (error != null) activity.toast(error.message)
    }
}
