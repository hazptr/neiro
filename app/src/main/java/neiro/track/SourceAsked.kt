package neiro.track

import dev.zacsweers.metro.Inject
import neiro.data.db.NeiroDb
import neiro.data.db.NeiroTables

/**
 * The series whose source gave its details and named no tracker id, whoever asked for them: it isn't asked again. Only
 * those of sources that named one for another series: one that doesn't yet may once its extension is updated.
 */
@Inject
class SourceAsked(private val db: NeiroDb) {

    suspend fun isAsked(mangaId: Long): Boolean =
        db.queryOne("SELECT manga_id FROM neiro_source_asked WHERE manga_id = ?", mangaId) { getLong(0) } != null

    /** Whether [source] named an id for any series. */
    suspend fun isKnown(source: Long): Boolean =
        db.queryOne("SELECT id FROM manga WHERE source_id = ? AND remote_trackers != '{}' LIMIT 1", source) {
            getLong(0)
        } != null

    suspend fun add(mangaId: Long) {
        if (db.execute(ADD, mangaId) > 0) db.changed(NeiroTables.SourceAsked)
    }

    internal companion object {
        /** After each fetch, so it looks only at the series of that source. */
        const val ADD = """
            INSERT OR IGNORE INTO neiro_source_asked(manga_id) SELECT id FROM manga WHERE id = ? AND EXISTS (
                SELECT 1 FROM manga o WHERE o.source_id = manga.source_id AND o.remote_trackers != '{}'
            )
        """
    }
}
