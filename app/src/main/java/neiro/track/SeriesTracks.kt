package neiro.track

import dev.zacsweers.metro.Inject
import eu.kanade.tachiyomi.data.track.TrackerManager
import neiro.story.StoryTrack
import tachiyomi.domain.track.model.Track

/** The trackers a series is on or about to be, as its page shows them. */
@Inject
class SeriesTracks(private val trackerManager: TrackerManager) {

    /** Those of the links [tracks] and of [picks], in their order in the settings. */
    fun of(tracks: List<Track>, picks: List<AutoTracking.Pick>): List<StoryTrack> {
        val linked = tracks.associateBy { it.trackerId }
        val picked = picks.filterNot { it.hasFailed }.associateBy { it.trackerId }
        return trackerManager.loggedInTrackers().mapNotNull { tracker ->
            val track = linked[tracker.id]
            val pick = picked[tracker.id]
            if (track == null && pick == null) return@mapNotNull null
            StoryTrack(
                trackerId = tracker.id,
                site = TrackFinder.trackerOf(tracker.id),
                status = (if (track != null) track.status else pick?.listed?.status)?.let(tracker::getStatus),
                place = if (track != null) track.lastChapterRead else pick?.listed?.place,
                score = if (track != null) {
                    tracker.displayScore(track).takeIf { track.score > 0 }
                } else {
                    pick?.listed?.score
                },
            )
        }
    }
}

/** The one of [tracks] the series is furthest on, then one with a score; [mine] is how far it is read here. */
internal fun furthest(tracks: List<StoryTrack>, mine: Double): StoryTrack? =
    tracks.maxWithOrNull(compareBy({ it.place ?: mine }, { it.score != null }, { -tracks.indexOf(it) }))
