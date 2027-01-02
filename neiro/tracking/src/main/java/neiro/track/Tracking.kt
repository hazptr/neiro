package neiro.track

import neiro.data.db.NeiroDb
import neiro.details.SeriesEditStore
import neiro.series.SeriesSettingStore
import tachiyomi.core.common.preference.PreferenceStore

/** Makes the parts of tracking, one of each: nobody else can. */
class Tracking(db: NeiroDb, edits: SeriesEditStore, settings: SeriesSettingStore, preferences: PreferenceStore) {
    val scans = ScanStore(db, edits)
    val choices = ReadyChoices(preferences)
    val matched = MatchedLinks(settings, db)
    val sourceAsked = SourceAsked(db)
}
