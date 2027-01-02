package neiro.track

import kotlinx.coroutines.CoroutineScope
import neiro.data.db.NeiroDb
import neiro.details.SeriesEditStore
import neiro.series.SeriesSettingStore
import neiro.trackers.Tracker
import tachiyomi.core.common.preference.PreferenceStore

/** Makes the parts of tracking, one of each: nobody else can. */
class Tracking(
    db: NeiroDb,
    edits: SeriesEditStore,
    settings: SeriesSettingStore,
    preferences: PreferenceStore,
    trackers: List<Tracker>,
    scope: CoroutineScope,
) {
    val logins = Logins(trackers, db, preferences, scope)
    val answers = TrackingAnswers(preferences, logins)
    val scans = ScanStore(db, edits)
    val choices = ReadyChoices(preferences)
    val wishes = Wishes(settings, logins)
    val matched = MatchedLinks(settings)
    val sourceAsked = SourceAsked(db)
}
