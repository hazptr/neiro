package neiro.uploads

import android.content.Intent
import android.graphics.Rect
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.withResumed
import ca.mpreg.webgpuviewer.viewer.ImagePage
import eu.kanade.tachiyomi.ui.main.MainActivity
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import neiro.app.OfflineErrors
import neiro.setup.GetSource
import neiro.setup.rememberGetSource
import tachiyomi.core.common.Constants
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.model.StubSource
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import kotlin.time.Duration.Companion.milliseconds

/**
 * In place of Retry and what is under it, for a [chapter] that failed: gets its source. Returns false, and is nothing,
 * while that is here.
 */
@Composable
fun getsSourceInReader(chapter: Chapter?, modifier: Modifier = Modifier): Boolean {
    val getSource = rememberGetSource(chapter ?: return false) ?: return false
    GetSourceButtons(chapter, getSource, modifier)
    return true
}

/**
 * Under what the high quality reader says between two chapters: that the one it goes [to] failed, and the same button,
 * while its source isn't here.
 */
@Composable
fun GetsSourceBetweenChapters(page: ImagePage.Compose, to: ReaderChapter?) {
    val state = to?.stateFlow?.collectAsState()?.value as? ReaderChapter.State.Error ?: return
    // Its view stays where it was while the reader draws the page itself
    val getSource = rememberGetSource(to.chapter) { page.isOnScreen && !page.presenting } ?: return
    Column(Modifier.padding(top = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = OfflineErrors.text(state.error)
                ?: stringResource(MR.strings.transition_pages_error, state.error.message.orEmpty()),
            style = MaterialTheme.typography.bodyMedium,
        )
        GetSourceButtons(to.chapter, getSource)
    }
}

@Composable
private fun GetSourceButtons(chapter: Chapter, getSource: GetSource, modifier: Modifier = Modifier) {
    Button(onClick = getSource.get, modifier = modifier, enabled = !getSource.running) {
        Text(stringResource(getSource.label))
    }
    OtherUploadsButton(chapter, modifier)
}

/** For the [chapter] that failed here. The reader opens again there once the user sees this and its source is here. */
@Composable
private fun rememberGetSource(chapter: Chapter, isShown: () -> Boolean = { true }): GetSource? {
    val activity = LocalActivity.current as? ReaderActivity ?: return null
    val manga = activity.viewModel.manga ?: return null
    Seen(isShown) { activity.uploads.reopens.sees(chapter.id, it) }
    return rememberGetSource(activity, manga, chapter.id)
}

/** Tells whether it is on the screen: a viewer has the pages near it ready, or keeps them for later. Not while [isShown] says no. */
@Composable
internal fun Seen(isShown: () -> Boolean = { true }, onChange: (Boolean) -> Unit) {
    val view = LocalView.current
    val change by rememberUpdatedState(onChange)
    val mayBeSeen by rememberUpdatedState(isShown)
    var at by remember { mutableStateOf(Offset.Zero) }
    Spacer(Modifier.onPlaced { at = it.positionInRoot() })
    LaunchedEffect(view) {
        val shown = Rect()
        var wasSeen = false
        try {
            // Compose isn't told when the view it is in is scrolled or put by
            while (true) {
                val isSeen = mayBeSeen() && view.isAttachedToWindow && view.getLocalVisibleRect(shown) &&
                    shown.contains(at.x.toInt(), at.y.toInt())
                if (isSeen != wasSeen) change(isSeen)
                wasSeen = isSeen
                delay(300.milliseconds)
            }
        } finally {
            if (wasSeen) change(false)
        }
    }
}

/** As the one for a series. */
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
)

/** The chapter that failed which the user is at, if any. */
internal class ReaderReopens {
    private val failed = MutableStateFlow<Long?>(null)

    /** Whether he [isSeen] where [chapterId] failed. */
    fun sees(chapterId: Long, isSeen: Boolean) {
        if (isSeen) failed.value = chapterId else failed.compareAndSet(chapterId, null)
    }

    /** That chapter, once he is at one while its source [isHere]. What he reads meanwhile isn't interrupted. */
    suspend fun await(isHere: Flow<Boolean>): Long =
        combine(isHere, failed) { here, chapterId -> chapterId.takeIf { here } }.filterNotNull().first()
}

/** The reader keeps the source it was opened with. One opened without it opens again, once, at a chapter that failed. */
@Composable
internal fun ReopensWithSource(activity: ReaderActivity) {
    LaunchedEffect(activity) {
        val source = activity.viewModel.state.mapNotNull { it.source }.first() as? StubSource ?: return@LaunchedEffect
        val chapterId = activity.uploads.run { reopens.await(sources.isHere(source.id)) }
        activity.lifecycle.withResumed {
            val intent = ReaderActivity.newIntent(activity, activity.viewModel.mangaId, chapterId)
            // The page it was to open on
            val before = activity.intent
            if (before.getLongExtra("chapter", -1L) == chapterId) before.extras?.let(intent::putExtras)
            activity.finish()
            activity.startActivity(intent)
        }
    }
}
