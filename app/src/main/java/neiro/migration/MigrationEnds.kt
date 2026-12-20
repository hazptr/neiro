package neiro.migration

import android.content.Context
import dev.zacsweers.metro.Inject
import eu.kanade.domain.manga.interactor.UpdateManga
import eu.kanade.tachiyomi.data.cache.CoverCache
import neiro.downloads.MigrationEnd
import neiro.downloads.MigrationSink
import tachiyomi.core.common.i18n.pluralStringResource
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.MangaUpdate
import tachiyomi.i18n.MR
import java.text.NumberFormat
import kotlin.time.Instant

/**
 * The library change that ends a migration once its downloads are settled ([MigrationEnd]), made by the move, or by the
 * recovery after the app stopped part way, which then says "Finished moving N downloads".
 */
@Inject
class MigrationEnds(
    private val context: Context,
    private val getManga: GetManga,
    private val updateManga: UpdateManga,
    private val coverCache: CoverCache,
    private val messages: MigrationMessages,
) : MigrationSink {

    override suspend fun end(end: MigrationEnd, placed: Int, failed: Int, recovered: Boolean): Boolean {
        if (end.cover && coverCache.hasCustomCover(end.current)) {
            getManga.await(end.target)?.let { target ->
                coverCache.getCustomCoverFile(end.current).inputStream().use {
                    coverCache.setCustomCoverToCache(target, it)
                }
            }
        }
        val updated = updateManga.awaitAll(
            listOfNotNull(
                MangaUpdate(end.current) { favoriteAt = null }.takeIf { end.replace && failed == 0 },
                MangaUpdate(end.target) {
                    favoriteAt = Instant.fromEpochMilliseconds(end.favoriteAt)
                    chapterFlags = end.chapterFlags
                    viewerFlags = end.viewerFlags
                    end.notes?.let { notes = it }
                },
            ),
        )
        if (!updated) return false
        if (recovered) message(end, placed, failed)?.let { messages.messages.trySend(MigrationMessage(it)) }
        return true
    }

    /** "Finished moving 148 downloads · 2 downloads not moved"; null when the migration had none. */
    private fun message(end: MigrationEnd, placed: Int, failed: Int): String? {
        if (placed == 0 && failed == 0) return null
        val numbers = NumberFormat.getIntegerInstance()
        val (done, notDone) = if (end.replace) {
            MR.plurals.neiro_migration_downloads_finished_moving to MR.plurals.neiro_migration_downloads_not_moved
        } else {
            MR.plurals.neiro_migration_downloads_finished_copying to MR.plurals.neiro_migration_downloads_not_copied
        }
        return listOfNotNull(
            context.pluralStringResource(done, placed, numbers.format(placed)).takeIf { placed > 0 },
            context.pluralStringResource(notDone, failed, numbers.format(failed)).takeIf { failed > 0 },
        ).joinToString(" · ")
    }
}
