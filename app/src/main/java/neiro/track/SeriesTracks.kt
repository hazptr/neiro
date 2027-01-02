package neiro.track

import dev.zacsweers.metro.Inject
import eu.kanade.tachiyomi.data.track.TrackerManager
import neiro.story.StoryTrack
import neiro.trackers.siteOf
import tachiyomi.domain.track.model.Track

/** The trackers a series is on or about to be, as its page shows them. */
@Inject
class SeriesTracks(private val trackerManager: TrackerManager, private val logins: Logins) {

    /** Those of the links [tracks] and of [picks], in their order in the settings. */
    fun of(tracks: List<Track>, picks: List<Pick>): List<StoryTrack> {
        val linked = tracks.associateBy { it.trackerId }
        val picked = picks.filterNot { it.hasFailed }.mapTo(HashSet()) { it.trackerId }
        return logins.all().mapNotNull { trackerManager.get(it.id) }.mapNotNull { tracker ->
            val track = linked[tracker.id]
            if (track == null && tracker.id !in picked) return@mapNotNull null
            StoryTrack(
                trackerId = tracker.id,
                site = siteOf(tracker.id),
                status = track?.let { tracker.getStatus(it.status) },
                place = track?.lastChapterRead,
                score = track?.takeIf { it.score > 0 }?.let(tracker::displayScore),
            )
        }
    }
}

/** The one of [tracks] the series is furthest on, then one with a score; [mine] is how far it is read here. */
internal fun furthest(tracks: List<StoryTrack>, mine: Double): StoryTrack? =
    tracks.maxWithOrNull(compareBy({ it.place ?: mine }, { it.score != null }, { -tracks.indexOf(it) }))
