package neiro.uploads

import dev.zacsweers.metro.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import neiro.data.db.NeiroDb
import neiro.library.HiddenSeries

/** Every group credited on a chapter of a library title, but those only locked views' titles credit. */
@Inject
class LibraryGroups(private val db: NeiroDb) {

    suspend fun all(): List<String> = withContext(Dispatchers.IO) {
        val shown = HiddenSeries.awaitVisible(
            db.query(
                """
                SELECT DISTINCT C.manga_id, S.value
                FROM chapter C, json_each(C.remote_scanlators) S
                WHERE C.manga_id IN (SELECT id FROM manga WHERE user_favorite_at IS NOT NULL)
                """.trimIndent(),
            ) { getLong(0)!! to getString(1) },
        ) { it.first }
        val groups = shown.mapNotNull { it.second }.distinct()
        ChapterUploads.distinctGroups(groups).sortedWith(String.CASE_INSENSITIVE_ORDER)
    }
}
