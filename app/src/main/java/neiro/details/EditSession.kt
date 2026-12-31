package neiro.details

import androidx.compose.runtime.Immutable
import tachiyomi.domain.manga.model.MangaCover
import java.io.File

/** A series in the editor; [cover] is the user's own, null for the [source]'s. It [hadCover] when it has or had one. */
@Immutable
internal data class SeriesDraft(
    val series: EditedSeries,
    val source: MangaCover,
    val cover: File? = null,
    val hadCover: Boolean = false,
) {
    /** What to show. The source's is the source's again before the user's is deleted. */
    val picture: MangaCover
        get() = if (hadCover) source.copy(url = cover?.path ?: source.url, isMangaFavorite = false) else source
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
    internal data class Step(val id: Long, val edits: SeriesEdits, val cover: File?)

    val id: Long get() = ids[at]

    /** Null until it is loaded. */
    val draft: SeriesDraft? get() = drafts[id]

    /** The series without what is being typed. */
    val settled: EditedSeries? get() = draft?.series?.let { if (before == null) it else it.copy(edits = before) }

    val isTyping: Boolean get() = before != null
    val isRun: Boolean get() = ids.size > 1
    val isLast: Boolean get() = at == ids.lastIndex
    val canUndo: Boolean get() = steps.isNotEmpty() || (before != null && before != draft?.series?.edits)
    val isEdited: Boolean get() = draft?.let { it.cover != null || !it.series.edits.isEmpty } == true

    fun loaded(id: Long, draft: SeriesDraft) = copy(drafts = drafts + (id to draft))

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
