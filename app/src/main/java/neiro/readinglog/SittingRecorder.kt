package neiro.readinglog

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.datetime.offsetAt
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * Makes one reader's sittings out of the pages it shows and the times it writes to history, and writes them to [log] in
 * [scope], the app's, on IO. A sitting goes on over a [BREAK] (the screen off, a look at another app) and ends with its
 * chapter.
 */
class SittingRecorder(private val log: ReadingLog, private val scope: CoroutineScope) {

    private class Seen(val pages: MutableSet<Int>, var finished: Boolean = false)

    /** What was shown of each chapter since its last [read]: the next chapter's pages come before this one's time. */
    private val seen = HashMap<Long, Seen>()

    private var chapterId = -1L
    private var endedAt = Instant.DISTANT_PAST
    private var sitting: Sitting? = null
    private var pages = emptySet<Int>()

    /** The reader shows the page at [page] of [chapterId], whose last one is at [last]. */
    @Synchronized
    fun shown(chapterId: Long, page: Int, last: Int?) {
        val chapter = seen.getOrPut(chapterId) { Seen(LinkedHashSet()) }
        // Again at the end, so the last one is where the reader is
        chapter.pages.remove(page)
        chapter.pages.add(page)
        if (page == last) chapter.finished = true
    }

    /** History takes [duration] ms of [chapterId], up to [end]. */
    @Synchronized
    fun read(chapterId: Long, end: Instant, duration: Long) {
        if (duration <= 0) return
        val now = seen.remove(chapterId) ?: Seen(LinkedHashSet())
        // The page still open, for a sitting that starts on it after a pause
        now.pages.lastOrNull()?.let { seen[chapterId] = Seen(linkedSetOf(it)) }

        val start = end - duration.milliseconds
        val before = sitting?.takeIf { this.chapterId == chapterId && start - endedAt < BREAK }
        pages = if (before == null) now.pages else pages + now.pages
        val startedAt = before?.startedAt ?: start
        val whole = Sitting(
            startedAt = startedAt,
            utcOffset = before?.utcOffset
                ?: (TimeZone.currentSystemDefault().offsetAt(startedAt).totalSeconds / 60),
            duration = duration.milliseconds + (before?.duration ?: 0.milliseconds),
            pages = pages.size,
            finished = now.finished || before?.finished == true,
        )
        this.chapterId = chapterId
        endedAt = end
        sitting = whole
        if (whole.duration >= MINIMUM) scope.launch(Dispatchers.IO) { log.record(chapterId, whole) }
    }

    private companion object {
        /** Less is a look, a wrong tap or a drag to the last page to mark it read, not reading. */
        val MINIMUM = 10.seconds

        val BREAK = 5.minutes
    }
}
