package neiro.track

import kotlinx.coroutines.CoroutineScope
import neiro.data.db.NeiroDb
import neiro.details.SeriesEditStore
import neiro.series.SeriesSettingStore
import neiro.trackers.Tracker
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.track.repository.TrackRepository

/**
 * Makes the parts of tracking, one of each: nobody else can. A series that [isHidden] is Local, locked or in incognito:
 * nothing of it leaves the phone by itself.
 */
class Tracking(
    db: NeiroDb,
    edits: SeriesEditStore,
    settings: SeriesSettingStore,
    preferences: PreferenceStore,
    trackers: List<Tracker>,
    scope: CoroutineScope,
    tracks: TrackRepository,
    catalog: Catalog,
    isHidden: suspend (Manga) -> Boolean,
) {
    val logins = Logins(trackers, db, preferences, scope)
    val answers = TrackingAnswers(preferences, logins)
    val scans = ScanStore(db, edits)
    val choices = ReadyChoices(preferences)
    val wishes = Wishes(settings, logins)
    val proofs = LinkProofs(settings)
    val identity = Identity(db, tracks, catalog, answers, wishes, proofs, isHidden)
    val sourceAsked = SourceAsked(db)
}
