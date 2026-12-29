package neiro.track

import eu.kanade.tachiyomi.data.database.models.Track
import java.util.concurrent.ConcurrentHashMap

/**
 * The dates of entries as their site has them, by the entries' ids. Only those changed here since are sent: a site may
 * have a year alone, which a [Track] can't hold and which would be lost.
 */
class SiteDates {
    private val known = ConcurrentHashMap<Long, Pair<Long, Long>>()

    /** The site has [entry] for the one with [id], or none. */
    fun know(id: Long, entry: Track?) {
        if (entry == null) {
            known.remove(id)
        } else {
            known[id] = entry.started_reading_date to entry.finished_reading_date
        }
    }

    fun isNewStart(entry: Track): Boolean = known[entry.remote_id]?.first != entry.started_reading_date

    fun isNewEnd(entry: Track): Boolean = known[entry.remote_id]?.second != entry.finished_reading_date
}
