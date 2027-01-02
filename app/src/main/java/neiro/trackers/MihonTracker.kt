package neiro.trackers

import tachiyomi.domain.manga.model.MangaTracker
import eu.kanade.tachiyomi.data.track.Tracker as AppTracker

/** One of the app's trackers, for the rules that don't know those. */
internal class MihonTracker(private val tracker: AppTracker) : Tracker {
    override val id: Long get() = tracker.id
    override val site: MangaTracker? get() = siteOf(id)
    override val name: String get() = tracker.name
    override val canBePrivate: Boolean get() = tracker.supportsPrivateTracking
    override val isLoggedIn: Boolean get() = tracker.isLoggedIn
}
