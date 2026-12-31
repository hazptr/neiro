package neiro.migrators

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import neiro.data.db.NeiroDb
import neiro.data.db.NeiroTables
import neiro.downloads.DownloadIndex
import neiro.library.SeriesKey
import neiro.readinglog.ReadingLog

/**
 * The highest source migrator version each library entry went through, per extension package, in
 * [NeiroTables.SourceMigrator]: an entry's rows go with it. Not in backups: restored entries are offered again, which
 * the API allows.
 */
@Inject
@SingleIn(AppScope::class)
class MigratorStore(
    private val db: NeiroDb,
    private val readingLog: ReadingLog,
    private val downloads: DownloadIndex,
) {

    /** The library's entries, the oldest first. */
    suspend fun entries(): List<OfferCandidate> =
        db.query("SELECT id, source_id FROM manga WHERE user_favorite_at IS NOT NULL ORDER BY id") {
            OfferCandidate(getLong(0)!!, getLong(1)!!)
        }

    /** Versions by manga id for [extension]'s migrators. */
    suspend fun versions(extension: String): Map<Long, Int> =
        db.query("SELECT manga_id, version FROM neiro_source_migrator WHERE extension = ?", extension) {
            getLong(0)!! to getLong(1)!!.toInt()
        }.toMap()

    /** Raises the version of [mangaIds] for [extension] to [version]; a higher one stays, deleted ids are left out. */
    suspend fun advance(extension: String, mangaIds: Collection<Long>, version: Int) {
        db.transaction {
            mangaIds.forEach { id ->
                db.execute(
                    """
                    INSERT INTO neiro_source_migrator(manga_id, extension, version)
                    SELECT ?, ?, ? WHERE EXISTS (SELECT 1 FROM manga WHERE id = ?)
                    ON CONFLICT(manga_id, extension) DO UPDATE SET version = max(version, excluded.version)
                    """.trimIndent(),
                    id,
                    extension,
                    version,
                    id,
                )
            }
        }
    }

    /**
     * Moves entry rows to their url in [sourceId], as one transaction. Each goes through a placeholder url first, so
     * entries swapping urls don't clash on Mihon's unique (source, url) key. Their sittings follow ([ReadingLog]), and
     * whose the files in the download folders are ([DownloadIndex]). What
     * another source had no tracker id for ([NeiroTables.SourceAsked]) is asked about again.
     */
    suspend fun move(sourceId: Long, urls: Map<Long, String>) {
        if (urls.isEmpty()) return
        readingLog.moving(urls.keys) {
            db.transaction {
                val from = db.query(
                    "SELECT id, source_id, remote_url FROM manga WHERE id IN (${urls.keys.joinToString { "?" }})",
                    *urls.keys.toTypedArray(),
                ) { getLong(0)!! to SeriesKey(getLong(1)!!, getString(2)!!) }
                downloads.seriesMoved(from.associate { (id, key) -> key to SeriesKey(sourceId, urls.getValue(id)) })
                urls.keys.forEach { id ->
                    db.execute("UPDATE manga SET remote_url = ? WHERE id = ?", "neiro-migrating:$id", id)
                }
                urls.forEach { (id, url) ->
                    db.execute(
                        """
                        DELETE FROM neiro_source_asked
                        WHERE manga_id IN (SELECT id FROM manga WHERE id = ? AND source_id != ?)
                        """.trimIndent(),
                        id,
                        sourceId,
                    )
                    db.execute("UPDATE manga SET source_id = ?, remote_url = ? WHERE id = ?", sourceId, url, id)
                }
                db.mihonChanged("manga")
            }
        }
    }
}
