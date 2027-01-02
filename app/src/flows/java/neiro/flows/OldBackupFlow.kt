package neiro.flows

import androidx.core.net.toUri
import eu.kanade.tachiyomi.data.backup.restore.BackupRestoreWorker
import eu.kanade.tachiyomi.data.backup.restore.RestoreOptions
import eu.kanade.tachiyomi.util.system.workManager
import kotlinx.coroutines.runBlocking
import neiro.db.TestDatabase
import org.junit.Assert.assertEquals
import java.io.File

/**
 * A backup made with 0.21.3.50 or Next 24, `next-24.tachibk`, brings back the library it was made of: that of
 * [TestDatabase.next24].
 */
class OldBackupFlow : Flow() {
    override val comics = emptyList<Comic>()

    override fun fill(home: Home) = home.isSetUp()

    override val parts = listOf<Phone.() -> Unit>({
        val backup = File(notes, "next-24.tachibk")
        backup.writeBytes(javaClass.getResource("/neiro/backup/next-24.tachibk")!!.readBytes())
        see("Library")
        BackupRestoreWorker.start(graph.context.workManager, backup.toUri(), RestoreOptions())
        until("the library, its settings and the reading log") {
            RESTORED_LAST.all { home.rows("SELECT count(*) FROM $it") != listOf(listOf("0")) }
        }
        val before = TestDatabase.next24(File(notes, "before.db")).use { old ->
            runBlocking { KEPT.map { (sql, columns) -> old.rows(sql, columns) } }
        }
        fun written(all: List<List<List<String?>>>) = all.joinToString("\n\n") { it.joinToString("\n") }
        assertEquals(
            written(before),
            written(
                KEPT.map { (sql, columns) ->
                    home.rows(sql.replace("last_chapter_read", "last_read_chapter"), columns)
                },
            ),
        )
    })

    private companion object {
        val RESTORED_LAST = listOf("neiro_read_sitting", "neiro_series_setting", "neiro_series_edit", "manga_track")

        /** What a backup has of the library, each with how many columns it is. */
        val KEPT = listOf(
            """
            SELECT remote_url, remote_title, remote_author, coalesce(remote_genre, '[]'), remote_alt_titles, user_favorite_at,
                user_notes, user_reader_flags, user_chapter_flags
            FROM manga WHERE user_favorite_at IS NOT NULL ORDER BY remote_url
            """ to 9,
            """
            SELECT remote_url, remote_name, remote_scanlators, remote_volume, remote_number, user_read, user_bookmark,
                user_last_page_read, remote_note
            FROM chapter ORDER BY remote_url
            """ to 9,
            """
            SELECT M.remote_url, tracker_id, remote_id, T.remote_url, coalesce(library_id, 0), title, last_chapter_read,
                total_chapters, status, score, start_date, finish_date, private
            FROM manga_track T JOIN manga M ON M.id = manga_id ORDER BY tracker_id
            """ to 13,
            """
            SELECT remote_url, read_at, read_duration FROM history JOIN chapter C ON C.id = chapter_id ORDER BY read_at
            """ to 3,
            """
            SELECT remote_url, name FROM manga_category MC JOIN manga M ON M.id = manga_id
            JOIN category C ON C.id = category_id ORDER BY name
            """ to 2,
            "SELECT scanlator FROM excluded_scanlator" to 1,
            "SELECT url, name, value FROM neiro_series_setting" to 3,
            "SELECT remote_url, edits FROM neiro_series_edit JOIN manga M ON M.id = manga_id" to 2,
            "SELECT url, chapter_url, origin, pending, hidden, file FROM neiro_kept_chapter" to 6,
            """
            SELECT C.name, P.name FROM neiro_category_parent JOIN category C ON C.id = category_id
            JOIN category P ON P.id = parent_id
            """ to 2,
            "SELECT url, title, chapter_url, started_at, duration, pages, finished FROM neiro_read_sitting " +
                "JOIN neiro_read_series S ON S.id = series_id" to 7,
        )
    }
}
