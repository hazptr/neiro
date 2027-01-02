package neiro.app

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import eu.kanade.tachiyomi.core.security.SecurityPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import mihon.app.di.appGraph
import mihon.core.metro.metroGraph
import mihon.data.cache.ChapterCache
import neiro.browse.BrowseGraph
import neiro.covers.LinkedCoversWorker
import neiro.details.SeriesPicturesGraph
import neiro.downloads.NotOnSourceGraph
import neiro.downloads.guarded
import neiro.home.HomePreferences
import neiro.home.HomeReaderGraph
import neiro.library.HiddenSeries
import neiro.library.ViewLocksGraph
import neiro.look.LookDraft
import neiro.messages.Messages
import neiro.preview.PreviewGraph
import neiro.series.SeriesSettingsGraph
import neiro.setup.Setup
import neiro.track.AutoTrackingGraph
import neiro.track.TrackingAnswers
import neiro.undo.ReadMarksGraph
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.model.ContentRating
import java.io.File
import kotlin.time.Duration.Companion.seconds

/** Neiro's version code is Mihon's times this, plus the Neiro release on top of that Mihon version. */
private const val NEIRO_VERSION_SCALE = 100

/** How long going to the background waits for queued series settings writes. */
private val FLUSH_ON_STOP = 2.seconds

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
     * From Mihon's `App.onCreate`, on the main thread. Moves what Neiro kept of the tachiyomix 1.7 members before Mihon
     * had its own into Mihon's: the series and chapter details in Neiro's tables (in the background), and the content
     * rating limit into [maxContentRating], the six tabs of before into today's, and the old settings for tracking into
     * the two answers of now. Loads the series settings and the kept rows in the background, and when the
     * app goes to the background (the process' ON_STOP) waits up to [FLUSH_ON_STOP] for the settings' queued writes, if
     * there are any. Stores the colors picked and not stored yet ([LookDraft]). Starts publishing the series locked library views hide, and locks those views again at ON_STOP.
     * Finishes the marks the app was closed under. Finds out whose the downloads may be that an older version left unclear.
     * Drops what was picked on trackers for a series whose library id is another's by now.
     * Keeps every language enabled while All languages is on. Keeps Home's saved pages to what may be kept. Gives a new install
     * its own defaults ([Setup.onAppStart]).
     * Keeps activities behind the system bars ([EdgeToEdge]), and the launcher icon the one picked ([LauncherIconSwitch]), and says what toasts would ([Messages]). Android waits for SharedPreferences' queued writes earlier, at each activity's onStop.
     */
    fun onCreate(
        app: Application,
        preferenceStore: PreferenceStore,
        maxContentRating: Preference<ContentRating>,
        scope: CoroutineScope,
    ) {
        app.registerActivityLifecycleCallbacks(EdgeToEdge)
        app.registerActivityLifecycleCallbacks(LauncherIconSwitch)
        Messages.start(app)
        carryContentRatingLimit(preferenceStore, maxContentRating)
        HomePreferences(preferenceStore).carryOldTabs()
        if (TrackingAnswers.hasOld(preferenceStore)) {
            app.metroGraph<AutoTrackingGraph>().trackingAnswers.carryOld()
        }
        TrackingAnswers.deleteOld(preferenceStore)
        scope.launch(Dispatchers.IO) { guarded(Unit) { app.metroGraph<AutoTrackingGraph>().autoTracking.dropStrays() } }
        // The pictures of categories, until 0.21.3.42
        scope.launch(Dispatchers.IO) { val _ = File(app.filesDir, "neiro_view_images").deleteRecursively() }
        Setup.onAppStart(preferenceStore, app.appGraph.basePreferences)
        scope.launch(Dispatchers.IO) { app.metroGraph<PreviewGraph>().previewStoreMove.run() }
        val seriesSettings = lazy { app.metroGraph<SeriesSettingsGraph>().seriesSettings }
        scope.launch(Dispatchers.IO) { seriesSettings.value.preload() }
        scope.launch(Dispatchers.IO) { app.metroGraph<NotOnSourceGraph>().keptChapters.preload() }
        scope.launch(Dispatchers.IO) {
            guarded(Unit) { app.metroGraph<NotOnSourceGraph>().chapterFiles.findSeries() }
        }
        scope.launch(Dispatchers.IO) { app.metroGraph<SeriesPicturesGraph>().seriesPictures.sweepBanners() }
        scope.launch(Dispatchers.IO) { LinkedCoversWorker.goOn(app) }
        scope.launch(Dispatchers.IO) { app.metroGraph<ReadMarksGraph>().readMarks.finishLeft() }
        scope.launch(Dispatchers.IO) { app.metroGraph<BrowseGraph>().browseLanguages.keepAll() }
        val viewLocks = app.metroGraph<ViewLocksGraph>().viewLocks
        viewLocks.publish()
        val home = app.metroGraph<HomeReaderGraph>()
        home.savedPages.watch(
            CoroutineScope(SupervisorJob() + Dispatchers.IO),
            locked = HiddenSeries.locked,
            secure = home.securityPreferences.secureScreen.changes()
                .map { it == SecurityPreferences.SecureScreenMode.ALWAYS },
        )
        ProcessLifecycleOwner.get().lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onStop(owner: LifecycleOwner) {
                    LookDraft.store()
                    // Locked views lock again when the app goes to the background, as Mihon's app lock does
                    viewLocks.relock()
                    LauncherIconSwitch.onAppStop(app)
                    // Not created yet: nothing written
                    if (seriesSettings.isInitialized()) seriesSettings.value.flushBlocking(FLUSH_ON_STOP)
                }
            },
        )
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
