package neiro.track

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import neiro.category.CategoryParents
import neiro.data.db.NeiroDb
import neiro.details.SeriesEditStore
import neiro.library.LibraryViewUpdate
import neiro.series.SeriesSettingStore
import tachiyomi.core.common.preference.PreferenceStore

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
    ): Tracking = Tracking(db, edits, settings, preferences)

    @Provides
    fun providesScanStore(tracking: Tracking): ScanStore = tracking.scans

    @Provides
    fun providesReadyChoices(tracking: Tracking): ReadyChoices = tracking.choices

    @Provides
    fun providesMatchedLinks(tracking: Tracking): MatchedLinks = tracking.matched

    @Provides
    fun providesSourceAsked(tracking: Tracking): SourceAsked = tracking.sourceAsked

    @Provides
    fun providesCategoriesWithin(parents: CategoryParents): CategoriesWithin =
        CategoriesWithin { LibraryViewUpdate.updateIds(it, parents.get()) ?: setOf(it) }
}
