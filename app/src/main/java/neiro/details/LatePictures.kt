package neiro.details

import kotlinx.coroutines.Deferred

/**
 * Brings series their pictures that have to load first: one the user picked, or a tracker's cover, which is part of a
 * filling or of Take all. It counts as long as the session [wants][EditSession.wanting] it. One that is still loading
 * when the editor closes gets to its series if that has the same cover then. All of it runs on one thread, [look] and
 * the like go elsewhere.
 */
internal class LatePictures(
    private val session: () -> EditSession?,
    private val change: ((EditSession) -> EditSession) -> Unit,
    private val look: suspend (PictureFrom) -> Picture?,
    /** Tells one cover of the user's for a series from another, once all he gave before is stored. */
    private val coverNow: (id: Long) -> Deferred<Any>,
    /** Gives it to a series that isn't in the editor. */
    private val store: suspend (id: Long, give: (SeriesDraft) -> SeriesDraft) -> Unit,
) {
    /** Those the editor was closed on, and the cover there was. A banner only changes in the editor. */
    private val late = HashMap<WantedPicture, Deferred<Any>?>()

    /** Gives the series shown the picture of [kind] the user picked: [give] puts into it what [load] gets. */
    suspend fun <T : Any> pick(kind: PictureKind, load: suspend () -> T, give: (SeriesDraft, T) -> SeriesDraft) {
        val session = session() ?: return
        bring(session.want(session.id, kind, isPicked = true), load, give)
    }

    /**
     * Gives series [id] the first cover that [told] have, as part of the [step] that took the rest of it. One that
     * shows already only goes for a larger one, and one of the user's stays where its size can't be told.
     */
    suspend fun take(id: Long, told: List<Reply.Told>, step: EditSession.Step?) {
        val session = session() ?: return
        val draft = session.drafts[id] ?: return
        val theirs = told.mapNotNull { one -> one.cover?.let { it to one.origin } }.ifEmpty { return }
        bring(session.want(id, PictureKind.COVER, isPicked = false, step), { larger(draft, theirs) }, SeriesDraft::with)
    }

    private suspend fun larger(draft: SeriesDraft, theirs: List<Pair<PictureFrom, Origin>>): OwnCover? {
        val from = draft.shownCover
        // Before theirs: once the editor is closed the file is gone
        val shown = from?.let { size(draft, it) }
        if (draft.cover != null && (shown?.area ?: 0) == 0L) return null
        return theirs.firstNotNullOfOrNull { (their, origin) ->
            size(draft, their)?.takeIf { from == null || it.isLargerThan(shown) }?.let { OwnCover(it.file, origin) }
        }
    }

    private suspend fun size(draft: SeriesDraft, from: PictureFrom) = draft.looked(from) ?: look(from)

    private suspend fun <T : Any> bring(
        picture: WantedPicture,
        load: suspend () -> T?,
        give: (SeriesDraft, T) -> SeriesDraft,
    ) {
        change { it.wanting(picture) }
        if (session()?.isWanting(picture) != true) return
        try {
            val its = load() ?: return
            val put = { draft: SeriesDraft -> give(draft, its) }
            settle(picture)
            if (picture in late) store(picture.id, put) else change { it.came(picture, put) }
        } finally {
            late -= picture
            change { it.without(picture) }
        }
    }

    /** The editor closes on [session]. */
    fun closed(session: EditSession) = session.stillWanted().forEach { picture ->
        late[picture] = if (picture.kind == PictureKind.COVER) coverNow(picture.id) else null
    }

    /** Drops those for series [id] that has got another cover since. */
    suspend fun settle(id: Long) = late.keys.filter { it.id == id }.forEach { settle(it) }

    private suspend fun settle(picture: WantedPicture) {
        val then = late[picture] ?: return
        if (coverNow(picture.id).await() != then.await()) late -= picture
    }

    /** The series [id] is in the editor again, and waits for its pictures there. */
    fun opened(id: Long) = late.keys.filter { it.id == id }.forEach { picture ->
        late -= picture
        change { it.wanting(picture) }
    }
}
