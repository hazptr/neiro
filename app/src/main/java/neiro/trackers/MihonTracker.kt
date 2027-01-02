package neiro.trackers

import eu.kanade.domain.track.service.TrackPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import tachiyomi.domain.manga.model.MangaTracker
import eu.kanade.tachiyomi.data.track.Tracker as AppTracker

/** One of the app's trackers, for the rules that don't know those. */
internal class MihonTracker(private val tracker: AppTracker, private val preferences: TrackPreferences) : Tracker {
    override val id: Long get() = tracker.id
    override val site: MangaTracker? get() = siteOf(id)
    override val name: String get() = tracker.name
    override val canBePrivate: Boolean get() = tracker.supportsPrivateTracking
    override val isLoggedIn: Boolean get() = tracker.isLoggedIn

    // Earlier versions stored it: another way to work it out would take each login for a new one
    override val login: Int
        get() = if (isLoggedIn) {
            (preferences.trackPassword(tracker).get() to preferences.trackToken(tracker).get()).hashCode()
        } else {
            0
        }

    override val logins: Flow<Int>
        get() = combine(
            tracker.isLoggedInFlow,
            preferences.trackPassword(tracker).changes(),
            preferences.trackToken(tracker).changes(),
        ) { _, _, _ -> login }

    override val account: String
        get() = preferences.trackUsername(tracker).get().takeIf { it != NO_NAME }
            ?: preferences.trackDisplayUsername(tracker).get()

    override fun logOut() = tracker.logout()

    private companion object {
        /** What Mihon has for the name of every user of some trackers. */
        const val NO_NAME = "user"
    }
}
