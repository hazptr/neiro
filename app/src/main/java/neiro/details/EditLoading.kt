package neiro.details

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import neiro.track.MatchList
import kotlin.time.Duration.Companion.seconds

/**
 * What trackers say of the series shown in the editor: asks them, fills in the blanks and looks at their pictures. All
 * of it is dropped once that series is left ([left]). [change] stores what it makes of the session; all here runs on the
 * thread of [scope], those it asks elsewhere.
 */
internal class EditLoading(
    private val scope: CoroutineScope,
    private val session: () -> EditSession?,
    private val change: ((EditSession) -> EditSession) -> Unit,
    /** What the tracker [who] says of a series, by the id of its entry there if it was picked; null to leave it out. */
    private val ask: suspend (mangaId: Long, who: Long, entry: Long?) -> Reply?,
    private val look: suspend (PictureFrom) -> Picture?,
    private val find: suspend (words: String) -> MatchList.Results,
) {
    /** What is asked for the series shown. */
    private var asking = scopeOfNow()
    private var searching: Job? = null

    /** The user had one of the series loaded, so the next ones load by themselves. */
    private var isForAll = false

    /** Its entry there, where that was picked for the last load. */
    private var entry: Long? = null

    /** The pictures on their way. */
    private val looking = HashSet<PictureFrom>()

    fun load() {
        val draft = session()?.draft ?: return
        isForAll = true
        start(draft.asks, entry = null)
    }

    /** Loads from [who] what it says of its [entry], which has to be picked for each series. */
    fun load(who: Long, entry: Long) {
        isForAll = true
        start(listOf(who), entry)
    }

    /** Another series is shown, which [isNext] or was there before. */
    fun shown(isNext: Boolean) {
        val draft = session()?.draft ?: return
        if (isNext && isForAll && draft.load == null && draft.asks.isNotEmpty()) start(draft.asks, entry = null)
    }

    /** The series [id] isn't shown any more. */
    fun left(id: Long) {
        letGo()
        change { session -> session.about(id) { it.copy(load = it.load?.stopped(), search = null) } }
    }

    /** The editor is closed. */
    fun close() {
        letGo()
        isForAll = false
    }

    private fun letGo() {
        asking.cancel()
        asking = scopeOfNow()
        looking.clear()
    }

    private fun scopeOfNow() = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext.job))

    private fun start(who: List<Long>, entry: Long?) {
        val id = session()?.id ?: return
        this.entry = entry
        letGo()
        change { session -> session.about(id) { it.copy(load = DetailsLoad(who.associateWith { Reply.Waiting })) } }
        asking.launch {
            var isLate = false
            val patience = launch {
                delay(PATIENCE)
                isLate = true
                fill(id, isLate = true)
            }
            who.map { one ->
                launch {
                    answered(id, one, ask(id, one, entry))
                    fill(id, isLate)
                }
            }.joinAll()
            patience.cancel()
        }
    }

    /** Asks all of them again, of which none had anything. */
    fun retry() = start(session()?.draft?.load?.replies.orEmpty().keys.toList(), entry)

    /** Asks [who] again, which failed. */
    fun retry(who: Long) {
        val id = session()?.id ?: return
        answered(id, who, Reply.Waiting)
        asking.launch { answered(id, who, ask(id, who, entry)) }
    }

    private fun answered(id: Long, who: Long, reply: Reply?) = loaded(id) { it.with(who, reply) }

    private fun loaded(id: Long, change: (DetailsLoad) -> DetailsLoad) =
        this.change { session -> session.about(id) { it.copy(load = it.load?.let(change)) } }

    /** Fills in the blanks, once: when all have answered, or when it [isLate] and one has. */
    private suspend fun fill(id: Long, isLate: Boolean) {
        val load = session()?.drafts?.get(id)?.load ?: return
        if (load.isFilled || load.told.isEmpty() || (load.isWaiting && !isLate)) return
        loaded(id) { it.copy(isFilled = true) }
        val step = take(id, load.told)
        val draft = session()?.drafts?.get(id) ?: return
        if (draft.cover != null || !draft.source.url.isNullOrBlank()) return
        val (cover, origin) = load.told.firstNotNullOfOrNull { told ->
            told.cover?.let { look(it) }?.let { it to told.origin }
        } ?: return
        val give = { its: SeriesDraft -> its.copy(cover = OwnCover(cover.file, origin), hadCover = true) }
        change { session -> if (step == null) session.stepped(id, give) else session.joined(step, give) }
    }

    /** Puts what [told] have into series [id]; gives the step, null when there was nothing to take. */
    fun take(id: Long, told: List<Reply.Told>, isAll: Boolean = false): EditSession.Step? {
        var step: EditSession.Step? = null
        change { session ->
            val before = if (isAll) session.left() else session
            before.filled(id, told, isAll).also { after ->
                step = after.lastStep.takeIf { it !== before.lastStep }
            }
        }
        return step
    }

    /** Has a look at the pictures [from] somewhere, for the series shown. */
    fun look(from: List<PictureFrom>) {
        val draft = session()?.draft ?: return
        val id = session()?.id ?: return
        from.filter { it !in draft.load?.pictures.orEmpty() && looking.add(it) }.forEach { one ->
            asking.launch {
                val picture = look(one)
                loaded(id) { it.copy(pictures = it.pictures + (one to picture)) }
                looking -= one
            }
        }
    }

    /** Looks for the series shown under other [words]. */
    fun search(words: String) {
        val id = session()?.id ?: return
        val asked = words.trim().ifEmpty { return }
        searching?.cancel()
        fun found(results: MatchList.Results) = change { session ->
            // One by its catalog alone
            session.about(id) { it.copy(search = MatchList.State(asked, trackerId = null, firstTracker = 0, results)) }
        }
        found(MatchList.Results.Searching)
        searching = asking.launch { found(find(asked)) }
    }

    private companion object {
        val PATIENCE = 5.seconds
    }
}
