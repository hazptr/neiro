package neiro.details

import androidx.compose.runtime.Immutable
import neiro.track.MatchList
import tachiyomi.domain.manga.model.MangaCover
import java.io.File

/** A cover the user gave a series, whose it was and the [link] it is from, null for that of a file. */
@Immutable
internal data class OwnCover(val file: File, val from: Origin? = null, val link: String? = null)

/**
 * A series in the editor; [cover] is the user's own, null for the [source]'s. It [hadCover] when it has or had one. The
 * edits only have the link of a cover ([SeriesEdits.cover]) that hasn't loaded since a restore.
 */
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

    /** What the user gave it as its picture of [kind], null for the source's. */
    fun own(kind: PictureKind): Any? = if (kind == PictureKind.COVER) cover else series.edits.banner

    fun with(cover: OwnCover): SeriesDraft = copy(cover = cover, hadCover = true)

    /** With the source's cover, whatever is still to come. */
    fun withoutCover(): SeriesDraft = copy(cover = null, series = series.copy(edits = series.edits.copy(cover = null)))
}

/**
 * A picture on its way to series [id]: one the user [picked][isPicked], or a tracker's. It [is part][isPart] of the step
 * [after], or comes as one of its own; without that step it isn't wanted any more.
 */
internal class WantedPicture(
    val id: Long,
    val kind: PictureKind,
    val isPicked: Boolean,
    val after: EditSession.Step?,
    val isPart: Boolean,
) {
    val at: Pair<Long, PictureKind> get() = id to kind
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
    /** The field that is typed in, once it is. */
    private val typing: Any? = null,
    /** Goes up with whatever changes a field but typing in it. */
    val revision: Int = 0,
    /** The [revision] since which the fields hold what they do: Undo, Next and the like put something else in them. */
    private val renewed: Int = 0,
    /** The pictures on their way. Whatever else is done with the one a series has ends that. */
    private val wanted: Map<Pair<Long, PictureKind>, WantedPicture> = emptyMap(),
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

    /**
     * Lays over what the visit to [field] began with what [change] makes of it, for each letter anew. What is typed in a
     * field as it was [drawn], at that [revision], before something else came into it is left out.
     */
    fun typed(field: Any, drawn: Int = revision, change: (EditedSeries) -> SeriesEdits): EditSession {
        if (drawn < renewed) return this
        // TalkBack may write in a field without a visit to it
        if (before != null && field != typing) return left().typed(field, change = change)
        val draft = draft ?: return this
        val from = settled ?: return this
        return copy(drafts = drafts + (id to draft.with(change(from))), before = from.edits, typing = field)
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
            .stepped(id) { it.with(change(it.series)) }.renewed()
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
            wanted = wanted.filterValues { it.id != id || from.own(it.kind) == to.own(it.kind) },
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
        }.copy(wanted = wanted)
    }

    /** A picture that series [id] is to get once it has loaded: one the user picked, or a tracker's, with its [step]. */
    fun want(id: Long, kind: PictureKind, isPicked: Boolean, step: Step? = null) =
        WantedPicture(id, kind, isPicked, step ?: lastStep?.takeIf { it.id == id }, isPart = step != null)

    /** Waits for [picture] in the place of any other; for a tracker's only while none the user picked is on its way. */
    fun wanting(picture: WantedPicture): EditSession = if (!picture.isPicked && wanted[picture.at]?.isPicked == true) {
        this
    } else {
        copy(wanted = wanted + (picture.at to picture))
    }

    fun isWanting(picture: WantedPicture): Boolean = wanted[picture.at] === picture

    /** Those on their way when the editor closes. */
    fun stillWanted(): Collection<WantedPicture> = wanted.values

    /** The series shown keeps the picture of [kind] it has. */
    fun keeping(kind: PictureKind): EditSession = copy(wanted = wanted - (id to kind))

    fun without(picture: WantedPicture): EditSession =
        if (isWanting(picture)) copy(wanted = wanted - picture.at) else this

    /** What came of [picture], which [give] puts into its series if it is still wanted. */
    fun came(picture: WantedPicture, give: (SeriesDraft) -> SeriesDraft): EditSession = when {
        !isWanting(picture) -> this
        picture.isPart && steps.any { it === picture.after } -> joined(picture.after!!, give)
        else -> stepped(picture.id, give)
    }.without(picture)

    /** With the cover that [give] brings as part of [step], and so there before each step that came after it. */
    private fun joined(step: Step, give: (SeriesDraft) -> SeriesDraft): EditSession {
        val at = steps.indexOfFirst { it === step }
        val now = give(drafts.getValue(step.id))
        return copy(
            drafts = drafts + (step.id to now),
            steps = steps.mapIndexed { i, one ->
                if (i > at &&
                    one.id == step.id
                ) {
                    one.copy(cover = now.cover)
                } else {
                    one
                }
            },
        )
    }

    /** All of the source's back. */
    fun reset(): EditSession =
        left().stepped(id) { it.copy(series = it.series.copy(edits = SeriesEdits.NONE), cover = null) }
            .run { copy(wanted = wanted.filterValues { it.id != id }) }.renewed()

    /** Before the last step, at the series it was made to. */
    fun undone(): EditSession {
        val left = left()
        val step = left.steps.lastOrNull() ?: return left
        val now = left.drafts.getValue(step.id)
        val old = now.with(step.edits).copy(cover = step.cover)
        return left.copy(
            at = ids.indexOf(step.id),
            drafts = left.drafts + (step.id to old),
            steps = left.steps.dropLast(1),
            revision = left.revision + 1,
            wanted = left.wanted.filterValues {
                it.after !== step && (it.id != step.id || now.own(it.kind) == old.own(it.kind))
            },
        ).renewed()
    }

    fun next(): EditSession =
        left().let { if (isLast) it else it.copy(at = at + 1, revision = it.revision + 1).renewed() }

    private fun renewed() = copy(renewed = revision)

    companion object {
        /** This with [edits], but those that say what the source does. */
        internal fun SeriesDraft.with(edits: SeriesEdits) =
            copy(series = series.copy(edits = edits.against(series.given)))
    }
}
