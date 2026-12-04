package neiro.migration

import com.hippo.unifile.UniFile
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tachiyomi.domain.chapter.model.Chapter
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** What the user is asked about one entry before its downloads move. */
class DownloadReview(
    /** The old entry's title. */
    val title: String,
    val oldSourceName: String,
    val targetSourceName: String,
    /** The old entry's downloaded chapters, in site order. */
    val oldChapters: List<Chapter>,
    /** The new entry's chapters, in site order. */
    val targets: List<Chapter>,
    val targetDownloaded: Set<Long>,
    val options: MatchOptions,
    val plan: List<DownloadMove>,
    /** The not-moved choice the review starts from. */
    val notMoved: NotMovedAction,
    /** The files are copied, the old entry keeps its downloads. */
    val copy: Boolean,
    /** In a bulk run: this entry's place and the run's size. Stop is offered and settings carry over. */
    val position: Pair<Int, Int>?,
    /** Old chapter id to its file name, for the downloads whose name the Local folder already has. */
    val localClashes: Map<Long, String>,
    /**
     * The downloads of [localClashes] whose Local copy holds the same bytes. Reads files, so only asked for once the
     * screen shows To Local; it gives up past a total size.
     */
    val localIdentical: suspend () -> Set<Long> = { emptySet() },
    /** Old chapter id to the names of its files in the old folder, before anything moves. */
    val fileNames: Map<Long, List<String>> = emptyMap(),
    /** Both entries' chapter counts, when the two sources read the same, to tell same-titled entries apart. */
    val chapterCounts: Pair<Int, Int>? = null,
    /** Copying: the size of each old chapter's download, by chapter id. */
    val sizes: (suspend () -> Map<Long, Long>)? = null,
    /** The two copies of a row that has two (null when it hasn't, or they can't be found). */
    val sides: suspend (row: ReviewRow, local: Boolean) -> CompareSides? = { _, _ -> null },
    /** The old entry's download folder is the new entry's too: its files can carry the new entry's names. */
    val shared: Boolean = false,
) {
    val inRun: Boolean get() = position != null
}

/** A copy of a chapter. [open] finds the entry and chapter to open it in the reader (null: it can't be). */
class ChapterCopy(val file: UniFile, val open: suspend () -> Pair<Long, Long>?)

/**
 * The copy that would come in, and the one already there; [keepBothName]: for a Local clash, the name Keep both gives
 * the incoming copy.
 */
class CompareSides(val incoming: ChapterCopy?, val existing: ChapterCopy?, val keepBothName: String?)

sealed interface ReviewResult {
    /**
     * Go ahead as [state] says (Skip all: every download kept with the old entry). [choiceShown]: the user went ahead
     * with the not-moved choice on screen ([ReviewState.choiceShown]; never for Skip all), so it carries on.
     */
    data class Confirm(val state: ReviewState, val choiceShown: Boolean) : ReviewResult

    /** End the bulk run before this entry. */
    data object Stop : ReviewResult

    /** Cancel this single migration before it changes anything. */
    data object Cancel : ReviewResult
}

/** Thrown by a migration the user stopped or cancelled from the review; the entry is left unmigrated. */
class MigrationStopped : CancellationException("Migration stopped from the download review")

/**
 * One review at a time, answered by [DownloadReviewHost]. The asking migration waits; cancelling it withdraws the
 * request.
 */
@Inject
@SingleIn(AppScope::class)
class DownloadReviewRequests {

    /** Holds the review's working state, so it outlives the dialog (rotation, a recreated activity). */
    class Pending(val review: DownloadReview, private val answer: CompletableDeferred<ReviewResult>) {
        private val _state = MutableStateFlow(ReviewState.start(review))
        val state: StateFlow<ReviewState> = _state.asStateFlow()

        fun update(change: (ReviewState) -> ReviewState) {
            _state.update(change)
        }

        private var identicalApplied = false
        private var identical: Set<Long>? = null

        /**
         * Gives Local clashes whose copies are identical their default ([ReviewState.withLocalDefaults]), once per
         * review, while the screen shows a Local clash ([ReviewState.localRows]). Called on the main thread then; a
         * cancel, or no clash shown any more once the files were read, leaves it to the next call. True when it
         * changed the state.
         */
        suspend fun applyLocalIdentical(): Boolean {
            if (identicalApplied || _state.value.localRows(review).isEmpty()) return false
            val ids = identical ?: review.localIdentical().also { identical = it }
            if (identicalApplied || _state.value.localRows(review).isEmpty()) return false
            identicalApplied = true
            if (ids.isEmpty()) return false
            val before = _state.value
            _state.update { it.withLocalDefaults(review, ids) }
            return _state.value != before
        }

        fun answer(result: ReviewResult) {
            answer.complete(result)
        }
    }

    private val mutex = Mutex()
    private val _pending = MutableStateFlow<Pending?>(null)
    val pending: StateFlow<Pending?> = _pending.asStateFlow()

    suspend fun ask(review: DownloadReview): ReviewResult = mutex.withLock {
        val answer = CompletableDeferred<ReviewResult>()
        val pending = Pending(review, answer)
        _pending.value = pending
        try {
            answer.await()
        } finally {
            _pending.compareAndSet(pending, null)
        }
    }
}

/**
 * Marks a bulk migration run in its coroutine context, with the old entries in run order ([entries], for "3 of 12").
 * Holds the settings the run's reviews start from; each answered review sets them for the entries after it.
 */
class MigrationRun(private val entries: List<Long> = emptyList()) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<MigrationRun>

    /** [mangaId]'s place in the run (from 1) and the run's size; null when it isn't in it. */
    fun position(mangaId: Long): Pair<Int, Int>? =
        entries.indexOf(mangaId).takeIf { it >= 0 }?.let { it + 1 to entries.size }

    /** Null until a review sets it: off. */
    @Volatile
    var allowAnyGroup: Boolean? = null

    @Volatile
    var groupMapping: Map<String, String> = emptyMap()

    /** Null until a review sets it: the remembered choice. */
    @Volatile
    var notMoved: NotMovedAction? = null

    /** What the run did with the downloads, said once when it ends. */
    internal val summary = DownloadsAnnouncer.Summary()
}
