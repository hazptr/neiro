package neiro.details

import androidx.compose.runtime.Immutable
import neiro.track.MatchList
import tachiyomi.domain.manga.model.MangaCover
import java.io.File

/** A cover the user gave a series, and whose it was; that is only known until the editor is closed. */
@Immutable
internal data class OwnCover(val file: File, val from: Origin? = null)

/** A series in the editor; [cover] is the user's own, null for the [source]'s. It [hadCover] when it has or had one. */
@Immutable
internal data class SeriesDraft(
    val series: EditedSeries,
    val source: MangaCover,
    val cover: OwnCover? = null,
    val hadCover: Boolean = false,
    /** Who can be asked about it, in the order that blanks are filled in. */
    val asks: List<Long> = emptyList(),
    val load: DetailsLoad? = null,
    /** The search for its entry, once one was begun. */
    val search: MatchList.State? = null,
) {
    /** What to show. The source's is the source's again before the user's is deleted. */
    val picture: MangaCover
        get() = if (hadCover) source.copy(url = cover?.file?.path ?: source.url, isMangaFavorite = false) else source
}

/**
 * Series [ids] edited one after another, and what Undo takes back. A visit to a field is one step whatever is typed in
 * it, and each letter already counts: what is typed is laid over what the visit began with.
 */
@Immutable
internal data class EditSession(
    val ids: List<Long>,
    val at: Int = 0,
    /** Those looked at so far. */
    val drafts: Map<Long, SeriesDraft> = emptyMap(),
    private val steps: List<Step> = emptyList(),
    /** The edits before what is being typed. */
    private val before: SeriesEdits? = null,
    /** Goes up with whatever changes a field but typing in it. */
    val revision: Int = 0,
) {
    @Immutable
    internal data class Step(val id: Long, val edits: SeriesEdits, val cover: OwnCover?)

    val id: Long get() = ids[at]

    /** Null until it is loaded. */
    val draft: SeriesDraft? get() = drafts[id]

    /** The series without what is being typed. */
    val settled: EditedSeries? get() = draft?.series?.let { if (before == null) it else it.copy(edits = before) }

    val lastStep: Step? get() = steps.lastOrNull()

    val isTyping: Boolean get() = before != null
    val isRun: Boolean get() = ids.size > 1
    val isLast: Boolean get() = at == ids.lastIndex
    val canUndo: Boolean get() = steps.isNotEmpty() || (before != null && before != draft?.series?.edits)
    val isEdited: Boolean get() = draft?.let { it.cover != null || !it.series.edits.isEmpty } == true

    fun loaded(id: Long, draft: SeriesDraft) = copy(drafts = drafts + (id to draft))

    /** Something about series [id] that is none of its details changed. */
    fun about(id: Long, change: (SeriesDraft) -> SeriesDraft): EditSession =
        drafts[id]?.let { copy(drafts = drafts + (id to change(it))) } ?: this

    /** The source of series [id] says something else now. */
    fun given(id: Long, given: SeriesDetails): EditSession {
        val draft = drafts[id]?.takeIf { it.series.given != given } ?: return this
        return copy(drafts = drafts + (id to draft.copy(series = draft.series.copy(given = given))))
    }

    /** Lays over what the visit to a field began with what [change] makes of it, for each letter anew. */
    fun typed(change: (EditedSeries) -> SeriesEdits): EditSession {
        val draft = draft ?: return this
        val from = settled ?: return this
        return copy(drafts = drafts + (id to draft.with(change(from))), before = from.edits)
    }

    /** The visit to a field is over. */
    fun left(): EditSession {
        if (before == null) return this
        val now = draft!!
        val isStep = now.series.edits != before
        return copy(
            steps = if (isStep) steps + Step(id, before, now.cover) else steps,
            before = null,
            revision = revision + 1,
        )
    }

    /** As one step, in the place of what was being typed. */
    fun picked(change: (EditedSeries) -> SeriesEdits): EditSession {
        val draft = draft ?: return this
        val from = settled ?: return this
        return copy(drafts = drafts + (id to draft.copy(series = from)), before = null, revision = revision + 1)
            .stepped(id) { it.with(change(it.series)) }
    }

    /** As one step, after what was being typed. */
    fun done(change: (EditedSeries) -> SeriesEdits): EditSession =
        left().let { left -> left.stepped(id) { it.with(change(it.series)) } }

    /** As one step of series [id], which may not be shown any more; what is being typed goes on. */
    fun stepped(id: Long, change: (SeriesDraft) -> SeriesDraft): EditSession {
        val now = drafts[id] ?: return this
        val typedFrom = before.takeIf { id == this.id }
        val from = if (typedFrom == null) now else now.copy(series = now.series.copy(edits = typedFrom))
        val to = change(from)
        if (to == from) return this
        return copy(
            drafts = drafts + (id to if (typedFrom == null) to else change(now)),
            steps = steps + Step(id, from.series.edits, from.cover),
            before = if (typedFrom == null) before else to.series.edits,
            // A field that waits for its first letter shows what came in
            revision = if (before == null) revision + 1 else revision,
        )
    }

    /**
     * What [told] have for series [id], as one step: in the place of blanks and of what came from them before, or with
     * [isAll] of all but numbers. What is being typed is no blank.
     */
    fun filled(id: Long, told: List<Reply.Told>, isAll: Boolean = false): EditSession {
        val now = drafts[id]?.series ?: return this
        val takes = takes(now, told, isAll)
        return stepped(id) { draft ->
            draft.with(takes.fold(draft.series) { series, take -> series.copy(edits = take(series)) }.edits)
        }
    }

    /** The cover that belongs to [step], once it is there; not when that was taken back or another one given since. */
    fun joined(step: Step, change: (SeriesDraft) -> SeriesDraft): EditSession {
        val at = steps.indexOfFirst { it === step }
        val draft = drafts[step.id]?.takeIf { at >= 0 && it.cover == step.cover } ?: return this
        val now = change(draft)
        return copy(
            drafts = drafts + (step.id to now),
            steps = steps.mapIndexed { i, one ->
                if (i > at && one.id == step.id && one.cover == step.cover) one.copy(cover = now.cover) else one
            },
        )
    }

    /** All of the source's back. */
    fun reset(): EditSession =
        left().stepped(id) { it.copy(series = it.series.copy(edits = SeriesEdits.NONE), cover = null) }

    /** Before the last step, at the series it was made to. */
    fun undone(): EditSession {
        val left = left()
        val step = left.steps.lastOrNull() ?: return left
        val now = left.drafts.getValue(step.id)
        return left.copy(
            at = ids.indexOf(step.id),
            drafts = left.drafts + (step.id to now.with(step.edits).copy(cover = step.cover)),
            steps = left.steps.dropLast(1),
            revision = left.revision + 1,
        )
    }

    fun next(): EditSession = left().let { if (isLast) it else it.copy(at = at + 1, revision = it.revision + 1) }

    companion object {
        /** This with [edits], but those that say what the source does. */
        internal fun SeriesDraft.with(edits: SeriesEdits) =
            copy(series = series.copy(edits = edits.against(series.given)))
    }
}
