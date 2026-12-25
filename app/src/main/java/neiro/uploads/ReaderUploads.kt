package neiro.uploads

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import eu.kanade.presentation.components.AdaptiveSheet
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import logcat.LogPriority
import neiro.app.OfflineErrors
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/** Switching to another upload of a chapter in the reader. */
object ReaderUploads {

    /** What [chapter] failed to open with. */
    internal class Failed(val chapter: Chapter, val message: String?)

    /** The list open over the reader. [closes]: nothing else is open, so closing the list closes the reader. */
    internal class Open(val uploads: SeriesUploads, val failed: Failed?, val closes: Boolean)

    internal class Model : ViewModel() {
        val open = MutableStateFlow<Open?>(null)

        /** The chapter the reader was started with is not to be had. */
        var hasNone = false
    }

    internal fun model(activity: ReaderActivity): Model =
        ViewModelProvider(activity, viewModelFactory { initializer { Model() } })[Model::class.java]

    /**
     * Whether the reader stays open though its first chapter failed with [error]: another try and its other uploads are
     * offered instead. Calls [otherwise] with the error when the series has no such chapter; the next call then returns
     * false.
     */
    fun offers(activity: ReaderActivity, error: Throwable, otherwise: (Throwable) -> Unit): Boolean {
        val model = model(activity)
        if (model.open.value != null || activity.viewModel.state.value.viewerChapters != null) return true
        if (model.hasNone) return false
        activity.lifecycleScope.launch {
            val uploads = of(activity, activity.intent.getLongExtra("chapter", -1L), alone = true)
            if (uploads != null) {
                val failed = Failed(uploads.copies.shown, OfflineErrors.message(activity, error))
                model.open.value = Open(uploads, failed, closes = true)
            } else {
                model.hasNone = true
                otherwise(error)
            }
        }
        return true
    }

    /** The chapter [chapterId] of the reader's series with its other uploads; null when it has none, unless it may be [alone]. */
    internal suspend fun of(activity: ReaderActivity, chapterId: Long, alone: Boolean = false): SeriesUploads? {
        val manga = activity.viewModel.manga ?: return null
        return withContext(Dispatchers.IO) {
            try {
                val chapters = ShownUploads.graph.chapterRepository
                    .getChapterByMangaId(manga.id, applyScanlatorFilter = true)
                val chapter = chapters.firstOrNull { it.id == chapterId } ?: return@withContext null
                val others = ChapterListFilter.others(chapters, ChapterListFilter.Settings.of(manga), chapterId)
                if (others.isEmpty() && !alone) null else SeriesUploads(manga, ChapterCopies(chapter, others))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e) { "Uploads: not read" }
                null
            }
        }
    }

    /**
     * Opens [picked] in place of the chapter of [open], and keeps it as its chapter's pick once it is open; the chapter
     * itself is tried again.
     */
    internal fun switch(activity: ReaderActivity, open: Open, picked: Chapter) {
        val model = model(activity)
        model.open.value = null
        val viewModel = activity.viewModel
        val left = viewModel.state.value.currentChapter?.takeIf { it.chapter.id == open.uploads.copies.shown.id }
        val place = left?.requestedPage ?: 0
        val pages = left?.pages?.size ?: 0
        val copies = open.uploads.copies.others + open.uploads.copies.shown
        val isRead = left?.chapter?.read == true || copies.any { it.read }
        activity.lifecycleScope.launch {
            val error = viewModel.openChapter(picked.id) { count -> landing(place, pages, count, picked.lastPageRead) }
            if (error != null) {
                if (open.closes) {
                    val failed = Failed(picked, OfflineErrors.message(activity, error))
                    model.open.value = Open(open.uploads, failed, closes = true)
                } else {
                    activity.toast(OfflineErrors.message(activity, error))
                }
                return@launch
            }
            if (picked.id == open.uploads.copies.shown.id) return@launch
            // The reader writes what it holds
            if (isRead) viewModel.state.value.currentChapter?.update { it.copy(read = true) }
            val manga = open.uploads.manga
            if (ChapterUploadsPreferences.instance.effectiveMode(manga) != ChapterUploads.Mode.ONE_PER_CHAPTER) {
                return@launch
            }
            withContext(NonCancellable + Dispatchers.IO) { UploadPicks.set(manga, copies, picked) }
        }
    }

    /**
     * The page of an upload with [count] pages to go on at, having left another with [pages] on [page]: the same share
     * of the chapter, rounded down, and the last page only from the last page, since that one marks it read. From the
     * first page (or nowhere: [pages] is 0) its own saved place, [own].
     */
    internal fun landing(page: Int, pages: Int, count: Int, own: Int): Int {
        val beforeLast = (count - 2).coerceAtLeast(0)
        return when {
            page <= 0 || pages <= 1 -> own.coerceIn(0, beforeLast)
            page >= pages - 1 -> count - 1
            else -> (page.toLong() * count / pages).toInt().coerceAtMost(beforeLast)
        }
    }
}

/** The other uploads of the chapter [chapterId] in the reader on screen, null while unknown or none. */
@Composable
private fun rememberUploads(activity: ReaderActivity?, chapterId: Long?): SeriesUploads? {
    val uploads by produceState<SeriesUploads?>(null, activity, chapterId) {
        value = null
        if (activity != null && chapterId != null) value = ReaderUploads.of(activity, chapterId)
    }
    return uploads
}

@Composable
private fun readerActivity(): ReaderActivity? = LocalActivity.current as? ReaderActivity

/** The chapter's group in the reader's menu, when it has other uploads; opens their list. */
@Composable
fun ReaderGroupButton() {
    val activity = readerActivity() ?: return
    val state by activity.viewModel.state.collectAsState()
    val uploads = rememberUploads(activity, state.currentChapter?.chapter?.id) ?: return
    TextButton(
        onClick = {
            ReaderUploads.model(activity).open.value = ReaderUploads.Open(uploads, failed = null, closes = false)
        },
        modifier = Modifier.widthIn(max = 128.dp),
    ) {
        Text(
            text = uploads.copies.shown.scanlator ?: stringResource(MR.strings.unknown),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Under an error: opens the list of the other uploads of [chapter], or of the one being read, when it has any. */
@Composable
fun OtherUploadsButton(chapter: Chapter?, modifier: Modifier = Modifier) {
    val activity = readerActivity() ?: return
    val state by activity.viewModel.state.collectAsState()
    val uploads = rememberUploads(activity, chapter?.id ?: state.currentChapter?.chapter?.id) ?: return
    Button(
        onClick = {
            ReaderUploads.model(activity).open.value = ReaderUploads.Open(uploads, failed = null, closes = false)
        },
        modifier = modifier,
    ) {
        Text(stringResource(MR.strings.neiro_uploads_others))
    }
}

/** Whether the chapter being opened failed, so nothing loads until another try. */
@Composable
fun ReaderActivity.hasFailedToOpen(): Boolean {
    val open by remember(this) { ReaderUploads.model(this).open }.collectAsState()
    return open?.closes == true
}

/** The list of uploads over the reader, while one is open. */
@Composable
fun ReaderUploadsHost() {
    val activity = readerActivity() ?: return
    val model = remember(activity) { ReaderUploads.model(activity) }
    val open = model.open.collectAsState().value ?: return
    AdaptiveSheet(
        onDismissRequest = {
            model.open.value = null
            if (open.closes) activity.finish()
        },
    ) {
        UploadList(
            uploads = open.uploads,
            onPick = { ReaderUploads.switch(activity, open, it) },
            onAutomatic = null,
            message = open.failed?.let { it.message ?: stringResource(MR.strings.unknown_error) },
            onRetry = { open.failed?.let { ReaderUploads.switch(activity, open, it.chapter) } },
        )
    }
}
