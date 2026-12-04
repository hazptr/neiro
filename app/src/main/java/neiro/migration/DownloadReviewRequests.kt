package neiro.migration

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
    /** What happens to the downloads that don't move (Keep, Delete or To Local). */
    val leftovers: OldDownloadsAction,
    /** The files are copied, the old entry keeps its downloads. */
    val copy: Boolean,
    /** Part of a bulk run: Stop is offered and group settings carry over to the rest of the run. */
    val inRun: Boolean,
    /** Copying: the size of each old chapter's download, by chapter id, for the space the copies need. */
    val sizes: (suspend () -> Map<Long, Long>)? = null,
)

/**
 * The review as the user is editing it: the rows, the group settings, and the rows whose target the user picked by
 * hand ([picks], old chapter id to target chapter id).
 */
data class ReviewState(
    val rows: List<DownloadMove>,
    val options: MatchOptions,
    val picks: Map<Long, Long> = emptyMap(),
) {
    /** A target takes one download, so selecting a row unselects another one going to the same chapter. */
    fun setChecked(index: Int, checked: Boolean): ReviewState {
        val targetId = rows[index].target?.id ?: return this
        return copy(
            rows = rows.mapIndexed { i, row ->
                when {
                    i == index -> row.copy(checked = checked)
                    checked && row.checked && row.target?.id == targetId -> row.copy(checked = false)
                    else -> row
                }
            },
        )
    }

    fun selectWhere(predicate: (DownloadMove) -> Boolean): ReviewState {
        val used = HashSet<Long>()
        return copy(
            rows = rows.map { row ->
                val target = row.target
                row.copy(checked = target != null && predicate(row) && used.add(target.id))
            },
        )
    }

    /** Row [index] now goes to [target], selected unless that would replace a download. */
    fun pick(review: DownloadReview, index: Int, target: Chapter): ReviewState {
        val old = rows[index].old
        val picked = DownloadMatcher.row(old, target, review.targetDownloaded, options.groupMapping)
        val placed = copy(
            rows = rows.toMutableList().also { it[index] = picked.copy(checked = false) },
            // A target goes to one row, so another row's pick of it is dropped
            picks = picks.filterValues { it != target.id } + (old.id to target.id),
        )
        return if (picked.checked) placed.setChecked(index, true) else placed
    }

    /**
     * Plans again with [newOptions]. Picked rows keep their target and selection while no other picked row took it;
     * the rest are matched among the targets left.
     */
    fun replan(review: DownloadReview, newOptions: MatchOptions): ReviewState {
        val byId = review.targets.associateBy { it.id }
        val kept = LinkedHashMap<Long, Chapter>()
        picks.forEach { (oldId, targetId) ->
            val target = byId[targetId] ?: return@forEach
            if (kept.values.none { it.id == targetId }) kept[oldId] = target
        }
        val planned = DownloadMatcher.plan(
            review.oldChapters.filter { it.id !in kept },
            review.targets.filter { target -> kept.values.none { it.id == target.id } },
            review.targetDownloaded,
            newOptions,
        ).associateBy { it.old.id }
        val checkedBefore = rows.associate { it.old.id to it.checked }
        val newRows = review.oldChapters.map { old ->
            val target = kept[old.id] ?: return@map planned.getValue(old.id)
            val row = DownloadMatcher.row(old, target, review.targetDownloaded, newOptions.groupMapping)
            row.copy(checked = checkedBefore[old.id] ?: row.checked)
        }
        return ReviewState(newRows, newOptions, kept.mapValues { it.value.id })
    }
}

sealed interface ReviewResult {
    /** Move the checked rows of [moves]; [options] are the group settings the user ended with. */
    data class Confirm(val moves: List<DownloadMove>, val options: MatchOptions) : ReviewResult

    /** Migrate the entry without moving its downloads. */
    data object Skip : ReviewResult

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
        private val _state = MutableStateFlow(ReviewState(review.plan, review.options))
        val state: StateFlow<ReviewState> = _state.asStateFlow()

        fun update(change: (ReviewState) -> ReviewState) {
            _state.update(change)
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
 * Marks a bulk migration run in its coroutine context. Holds the group settings the run's reviews start from;
 * a confirmed review updates them for the entries after it.
 */
class MigrationRun : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<MigrationRun>

    /** Null until a review sets it: the bulk sheet's preference. */
    @Volatile
    var allowAnyGroup: Boolean? = null

    @Volatile
    var groupMapping: Map<String, String> = emptyMap()
}
