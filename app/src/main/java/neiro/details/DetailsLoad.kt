package neiro.details

import androidx.compose.runtime.Immutable
import java.io.File

/** What came of asking a tracker about a series. */
internal sealed interface Reply {
    data object Waiting : Reply

    /** What the tracker [who] says: its details as a source would have them, and its [cover]. */
    @Immutable
    data class Told(val who: Long, val details: SeriesDetails, val cover: PictureFrom? = null) : Reply {
        val origin: Origin get() = Origin.tracker(who)
    }

    data object NotFound : Reply

    /** [isOffline]: for want of a connection. */
    data class Failed(val isOffline: Boolean) : Reply
}

/** A picture as it was loaded, its size null when that can't be told. */
@Immutable
internal data class Picture(val file: File, val width: Int?, val height: Int?) {
    val area: Long get() = (width ?: 0).toLong() * (height ?: 0)
    fun isLargerThan(other: Picture?): Boolean = area > (other?.area ?: 0)
}

/** What the trackers say of a series that the user had asked, until the editor is closed. */
@Immutable
internal data class DetailsLoad(
    /** By tracker, in the order that blanks are filled in. */
    val replies: Map<Long, Reply>,
    /** Blanks are filled once; what comes later is only offered. */
    val isFilled: Boolean = false,
    /** Those looked at, null for one that didn't load. */
    val pictures: Map<PictureFrom, Picture?> = emptyMap(),
) {
    enum class Outcome { LOADING, OFFLINE, FAILED, NOT_FOUND, LOADED }

    val told: List<Reply.Told> = replies.values.filterIsInstance<Reply.Told>()

    val isWaiting: Boolean get() = Reply.Waiting in replies.values

    val outcome: Outcome
        get() = when {
            isFilled -> Outcome.LOADED
            isWaiting || told.isNotEmpty() -> Outcome.LOADING
            replies.values.any { it is Reply.Failed && it.isOffline } -> Outcome.OFFLINE
            replies.values.any { it is Reply.Failed } -> Outcome.FAILED
            else -> Outcome.NOT_FOUND
        }

    /** With the [reply] of [who], null for one that is to be left out. */
    fun with(who: Long, reply: Reply?): DetailsLoad = when {
        who !in replies -> this
        reply == null -> copy(replies = replies - who)
        else -> copy(replies = replies + (who to reply))
    }

    /** Without what is still waited for; null when nothing is there yet. */
    fun stopped(): DetailsLoad? =
        if (outcome == Outcome.LOADING) null else copy(replies = replies.filterValues { it != Reply.Waiting })
}

/** A picture there is to choose: the [source]'s, the user's own without an [origin], or a tracker's. */
@Immutable
data class PictureChoice(val from: PictureFrom, val origin: Origin?, val isSource: Boolean, val isShown: Boolean)

/** Which of a series' pictures. */
enum class PictureKind { COVER, BANNER }

/** Whether [cover], of the tracker that has [theirs] now, is that one, as it is taken for without a link. */
private fun isFrom(cover: OwnCover?, theirs: PictureFrom?) = cover?.link == null || cover.link == theirs?.address

/** Those of [kind] to choose from: today's source first, then the user's, then each tracker's. */
internal fun SeriesDraft.choices(kind: PictureKind): List<PictureChoice> {
    val told = load?.told.orEmpty()
    val edit = OneField.Banner.edit(series.edits)
    val isCover = kind == PictureKind.COVER
    val given = if (isCover) source.url.orEmpty() else OneField.Banner.given(series.given)
    val own = if (isCover) cover?.let { PictureFrom.Kept(it.file) } else edit?.let { PictureFrom.at(it.value) }
    val origin = if (isCover) cover?.from else edit?.from
    val theirs = told.mapNotNull { one ->
        val from = if (isCover) one.cover else PictureFrom.at(OneField.Banner.given(one.details))
        // Another one may have come from it before
        val isShown = one.origin == origin && if (isCover) isFrom(cover, one.cover) else from == own
        from?.let { PictureChoice(it, one.origin, isSource = false, isShown) }
    }
    val isEdited = if (isCover) cover != null else edit != null
    return listOfNotNull(
        if (given.isEmpty()) {
            null
        } else {
            PictureChoice(PictureFrom.Source(given, source.sourceId), null, isSource = true, isShown = !isEdited)
        },
        if (own == null || theirs.any { it.isShown }) {
            null
        } else {
            PictureChoice(own, origin, isSource = false, isShown = true)
        },
    ) + theirs
}
