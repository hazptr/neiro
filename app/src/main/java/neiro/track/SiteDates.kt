package neiro.track

import eu.kanade.tachiyomi.data.database.models.Track
import tachiyomi.domain.track.model.TrackDate
import java.util.concurrent.ConcurrentHashMap

/**
 * The dates of entries as their site has them, by the entries' ids. Only those changed here since are sent: a site may
 * have a year alone, which a [Track] can't hold and which would be lost.
 */
class SiteDates {
    private val known = ConcurrentHashMap<Long, Dates>()

    /** The site has [entry] for the one with [id], or none. */
    fun know(id: Long, entry: Track?) {
        if (entry == null) {
            known.remove(id)
        } else {
            known[id] = Dates(entry.started_reading_date, entry.finished_reading_date)
        }
    }

    fun isNewStart(entry: Track): Boolean =
        known[entry.remote_id]?.let { it.start == entry.started_reading_date } != true

    fun isNewEnd(entry: Track): Boolean = known[entry.remote_id]?.let { it.end == entry.finished_reading_date } != true

    private class Dates(val start: TrackDate?, val end: TrackDate?)
}
