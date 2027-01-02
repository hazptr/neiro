package neiro.track

import eu.kanade.tachiyomi.data.database.models.Track
import kotlinx.datetime.TimeZone
import tachiyomi.domain.track.model.TrackDate
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/** Whether the user neither read on, up to [place] here, nor changed [entry], what his list has now. */
internal fun Added.isUntouched(entry: Track, place: Double): Boolean = place <= this.place &&
    entry.status == status &&
    entry.last_chapter_read.toLong() == chapter &&
    entry.last_volume_read.toLong() == volume &&
    entry.score == score &&
    entry.private == isPrivate &&
    isAbout(entry.started_reading_date, started) &&
    isAbout(entry.finished_reading_date, finished)

/** [entry] was put on the list [now]. */
internal fun Added.Companion.of(entry: Track, place: Double, now: Instant) = Added(
    place = place,
    status = entry.status,
    // Most sites count whole ones
    chapter = entry.last_chapter_read.toLong(),
    score = entry.score,
    isPrivate = entry.private,
    started = timeOf(entry.started_reading_date) ?: now.toEpochMilliseconds(),
    finished = timeOf(entry.finished_reading_date) ?: now.toEpochMilliseconds(),
    volume = entry.last_volume_read.toLong(),
)

private fun timeOf(date: TrackDate?): Long? = date?.toInstant(TimeZone.UTC)?.toEpochMilliseconds()

/** A site may give a date without its time, or by its own clock, and not every one keeps any. */
private fun isAbout(date: TrackDate?, time: Long): Boolean =
    timeOf(date).let { it == null || it - time in -CLOSE..CLOSE }

private val CLOSE = 2.days.inWholeMilliseconds
