package neiro.track

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import eu.kanade.domain.track.service.TrackPreferences
import eu.kanade.tachiyomi.data.track.TrackerManager
import kotlinx.coroutines.CoroutineScope
import mihon.core.metro.AppCoroutineScope
import neiro.category.CategoryParents
import neiro.data.db.NeiroDb
import neiro.details.SeriesEditStore
import neiro.library.LibraryViewUpdate
import neiro.series.SeriesSettingStore
import neiro.trackers.MihonTracker
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.domain.track.repository.TrackRepository

/** Hands `:neiro:tracking` what it needs, and its parts to the app. */
@BindingContainer
@ContributesTo(AppScope::class)
object TrackingBindings {

    @Provides
    @SingleIn(AppScope::class)
    fun providesTracking(
        db: NeiroDb,
        edits: SeriesEditStore,
        settings: SeriesSettingStore,
        preferences: PreferenceStore,
        trackerManager: TrackerManager,
        trackPreferences: TrackPreferences,
        tracks: TrackRepository,
        catalog: MangaBakaCatalog,
        hidden: HiddenFromSites,
        @AppCoroutineScope scope: CoroutineScope,
    ): Tracking {
        val trackers = trackerManager.trackers.map { MihonTracker(it, trackPreferences) }
        return Tracking(db, edits, settings, preferences, trackers, scope, tracks, catalog, hidden::isHidden)
    }

    @Provides
    fun providesLogins(tracking: Tracking): Logins = tracking.logins

    @Provides
    fun providesTrackingAnswers(tracking: Tracking): TrackingAnswers = tracking.answers

    @Provides
    fun providesScanStore(tracking: Tracking): ScanStore = tracking.scans

    @Provides
    fun providesReadyChoices(tracking: Tracking): ReadyChoices = tracking.choices

    @Provides
    fun providesWishes(tracking: Tracking): Wishes = tracking.wishes

    @Provides
    fun providesLinkProofs(tracking: Tracking): LinkProofs = tracking.proofs

    @Provides
    fun providesIdentity(tracking: Tracking): Identity = tracking.identity

    @Provides
    fun providesSourceAsked(tracking: Tracking): SourceAsked = tracking.sourceAsked

    @Provides
    fun providesCategoriesWithin(parents: CategoryParents): CategoriesWithin =
        CategoriesWithin { LibraryViewUpdate.updateIds(it, parents.get()) ?: setOf(it) }
}
