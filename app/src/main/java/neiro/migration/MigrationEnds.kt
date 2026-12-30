package neiro.migration

import android.content.Context
import dev.zacsweers.metro.Inject
import neiro.downloads.MigrationEnd
import neiro.downloads.MigrationSink
import neiro.look.counted
import tachiyomi.i18n.MR

/**
 * The library change that ends a migration once its downloads are settled ([MigrationEnd]), made by the move, or by the
 * recovery after the app stopped part way, which then says "Finished moving N downloads".
 */
@Inject
class MigrationEnds(
    private val context: Context,
    private val messages: MigrationMessages,
    private val takesAlong: TakesAlong,
) : MigrationSink {

    override suspend fun end(end: MigrationEnd, placed: Int, failed: Int, recovered: Boolean): Boolean {
        if (!takesAlong(end, leaves = end.replace && failed == 0, withTracking = true)) return false
        if (recovered) message(end, placed, failed)?.let { messages.messages.trySend(MigrationMessage(it)) }
        return true
    }

    /** "Finished moving 148 downloads · 2 downloads not moved"; null when the migration had none. */
    private fun message(end: MigrationEnd, placed: Int, failed: Int): String? {
        if (placed == 0 && failed == 0) return null
        val (done, notDone) = if (end.replace) {
            MR.plurals.neiro_migration_downloads_finished_moving to MR.plurals.neiro_migration_downloads_not_moved
        } else {
            MR.plurals.neiro_migration_downloads_finished_copying to MR.plurals.neiro_migration_downloads_not_copied
        }
        return listOfNotNull(context.counted(done, placed), context.counted(notDone, failed)).joinToString(" · ")
    }
}
