package neiro.app

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import mihon.core.metro.metroGraph
import mihon.data.cache.ChapterCache
import neiro.preview.PreviewGraph
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.model.ContentRating

/** Neiro's version code is Mihon's times this, plus the Neiro release on top of that Mihon version. */
private const val NEIRO_VERSION_SCALE = 100

/** Raised when cached page lists from older builds are known to be wrong; see [clearStalePageLists]. */
private const val PAGE_LIST_EPOCH = 2

/** Neiro's additions to app startup, called from Mihon's App. */
object NeiroStartup {

    /** Mihon's migrations are numbered by Mihon's version codes, which Neiro's multiply by 100. */
    fun toMihonVersionCode(code: Int): Int = if (code >= NEIRO_VERSION_SCALE) code / NEIRO_VERSION_SCALE else code

    /**
     * Drops page lists cached by builds that could not attach source audio to them: a chapter read
     * on one of those would otherwise stay silent until its cache entry expired. Bump
     * [PAGE_LIST_EPOCH] whenever a fix changes what a cached page list should contain.
     */
    fun clearStalePageLists(
        preferenceStore: PreferenceStore,
        chapterCache: () -> ChapterCache,
        scope: CoroutineScope,
        previousVersionCode: Int,
    ) {
        val epoch = preferenceStore.getInt(Preference.appStateKey("neiro_page_list_epoch"), 0)
        if (epoch.get() >= PAGE_LIST_EPOCH) return
        epoch.set(PAGE_LIST_EPOCH)
        if (previousVersionCode == 0) return
        scope.launch(Dispatchers.IO) {
            val deleted = chapterCache().clear()
            logcat { "Cleared $deleted cached chapter files from before page list epoch $PAGE_LIST_EPOCH" }
        }
    }

    /**
     * Moves what Neiro kept of the tachiyomix 1.7 members before Mihon had its own into Mihon's: the series and
     * chapter details in Neiro's tables (in the background), and the content rating limit into [maxContentRating].
     */
    fun retirePreviewStore(
        app: Application,
        preferenceStore: PreferenceStore,
        maxContentRating: Preference<ContentRating>,
        scope: CoroutineScope,
    ) {
        carryContentRatingLimit(preferenceStore, maxContentRating)
        scope.launch(Dispatchers.IO) { app.metroGraph<PreviewGraph>().previewStoreMove.run() }
    }

    /** Neiro's own content rating limit, if the user set one (also from a restored backup), replaces Mihon's. */
    internal fun carryContentRatingLimit(
        preferenceStore: PreferenceStore,
        maxContentRating: Preference<ContentRating>,
    ) {
        val limit = preferenceStore.getString("pref_neiro_content_rating_limit")
        if (!limit.isSet()) return
        ContentRating.entries.find { it.name == limit.get() }?.let(maxContentRating::set)
        limit.delete()
    }
}
