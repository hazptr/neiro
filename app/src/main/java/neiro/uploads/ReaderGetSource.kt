package neiro.uploads

import android.content.Intent
import androidx.activity.compose.LocalActivity
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import eu.kanade.tachiyomi.ui.main.MainActivity
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import kotlinx.coroutines.launch
import neiro.setup.GetSource
import neiro.setup.rememberGetSource
import tachiyomi.core.common.Constants
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import tachiyomi.presentation.core.i18n.stringResource

/**
 * In place of Retry and what is under it, for a [chapter] that failed: gets its source. Returns false, and is nothing,
 * while that is here.
 */
@Composable
fun getsSourceInReader(chapter: Chapter?, modifier: Modifier = Modifier): Boolean {
    val activity = LocalActivity.current as? ReaderActivity ?: return false
    val manga = activity.viewModel.manga ?: return false
    val getSource = rememberGetSource(activity, manga, chapter?.id ?: return false) ?: return false
    Button(onClick = getSource.get, modifier = modifier, enabled = !getSource.running) {
        Text(stringResource(getSource.label))
    }
    OtherUploadsButton(chapter, modifier)
    return true
}

/** As the one for a series. The reader keeps the source it was opened with, so it opens again once that is here. */
@Composable
internal fun rememberGetSource(activity: ReaderActivity, manga: Manga, chapterId: Long): GetSource? = rememberGetSource(
    source = manga.source,
    mangaId = manga.id,
    chapterId = chapterId,
    // The series' page has the way
    onMigrate = {
        activity.startActivity(
            Intent(activity, MainActivity::class.java)
                .setAction(Constants.SHORTCUT_MANGA)
                .putExtra(Constants.MANGA_EXTRA, manga.id)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),
        )
        activity.finish()
    }.takeIf { manga.favorite },
    says = true,
    onArrive = {
        val _ = activity.lifecycleScope.launch {
            activity.lifecycle.withResumed {
                activity.finish()
                activity.startActivity(ReaderActivity.newIntent(activity, manga.id, chapterId))
            }
        }
    },
)
