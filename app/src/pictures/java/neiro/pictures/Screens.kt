package neiro.pictures

import android.graphics.Bitmap
import android.os.SystemClock
import android.view.MotionEvent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.ZeroCornerSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.preference.PreferenceManager
import dev.zacsweers.metrox.viewmodel.metroViewModel
import eu.kanade.core.preference.PreferenceMutableState
import eu.kanade.core.preference.asState
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.presentation.history.HistoryScreen
import eu.kanade.presentation.history.HistoryUiModel
import eu.kanade.presentation.library.DisplayPage
import eu.kanade.presentation.library.components.LibraryContent
import eu.kanade.presentation.manga.MangaScreen
import eu.kanade.presentation.more.settings.screen.SettingsMainScreen
import eu.kanade.presentation.more.settings.screen.SettingsTrackingScreen
import eu.kanade.presentation.reader.appbars.ReaderAppBars
import eu.kanade.presentation.reader.components.ChapterNavigatorType
import eu.kanade.presentation.theme.TachiyomiTheme
import eu.kanade.presentation.track.TrackChapterSelector
import eu.kanade.presentation.track.TrackDateSelector
import eu.kanade.presentation.track.TrackScoreSelector
import eu.kanade.presentation.track.TrackStatusSelector
import eu.kanade.presentation.updates.UpdateScreen
import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.ui.history.HistoryViewModel
import eu.kanade.tachiyomi.ui.home.HomeRoute
import eu.kanade.tachiyomi.ui.home.TopLevelRoute
import eu.kanade.tachiyomi.ui.library.LibraryItem
import eu.kanade.tachiyomi.ui.library.LibrarySettingsViewModel
import eu.kanade.tachiyomi.ui.manga.MangaViewModel
import eu.kanade.tachiyomi.ui.manga.track.TrackItem
import eu.kanade.tachiyomi.ui.manga.track.TrackerRemoveScreen
import eu.kanade.tachiyomi.ui.reader.setting.ReaderOrientation
import eu.kanade.tachiyomi.ui.reader.setting.ReadingMode
import eu.kanade.tachiyomi.ui.updates.UpdatesItem
import eu.kanade.tachiyomi.ui.updates.UpdatesViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.toLocalDateTime
import mihon.app.di.appGraph
import mihon.core.common.MangaOrdinal
import mihon.core.navigation.rememberNavigator
import mihon.presentation.core.util.isTabletUi
import neiro.browse.BrowseActions
import neiro.browse.BrowseHomeContent
import neiro.browse.BrowseHomeState
import neiro.browse.BrowseSearchContent
import neiro.browse.GetSourcesContent
import neiro.browse.LanguageList
import neiro.browse.UPDATES
import neiro.browse.languageRows
import neiro.browse.languageSheetTitle
import neiro.chapters.ChapterSheetActions
import neiro.chapters.ChapterSheetState
import neiro.chapters.GroupsSummary
import neiro.details.PictureKind
import neiro.discover.TryNextSeries
import neiro.downloads.QueueStatus
import neiro.downloads.QueueWait
import neiro.explorer.unclearWidth
import neiro.home.Away
import neiro.home.HomeActions
import neiro.home.HomeContent
import neiro.home.HomeLayout
import neiro.home.HomePage
import neiro.home.HomePreferences
import neiro.home.HomeSeries
import neiro.home.HomeTabs
import neiro.home.LocalHomeWords
import neiro.home.NewSeries
import neiro.home.PageCrop
import neiro.home.PageImages
import neiro.home.SavedPage
import neiro.home.TryNextActions
import neiro.library.AllViewsList
import neiro.library.LibraryViews
import neiro.library.SeriesKey
import neiro.library.ViewLock
import neiro.library.ViewLocks
import neiro.look.CoverNode
import neiro.look.OpeningPlaces
import neiro.look.TabMark
import neiro.look.appLook
import neiro.look.clockHeight
import neiro.look.hasColumns
import neiro.look.lookColors
import neiro.look.lookSheetTop
import neiro.preview.ChapterLanguageDisplay
import neiro.settings.AppearanceScreen
import neiro.settings.NeiroSettingsScreen
import neiro.setup.FoundBackup
import neiro.setup.LikeApp
import neiro.setup.Need
import neiro.setup.RestoreActions
import neiro.setup.RestoreFromActions
import neiro.setup.RestoreFromContent
import neiro.setup.RestoreFromState
import neiro.setup.RestorePage
import neiro.setup.RestoreProgress
import neiro.setup.RestoreStage
import neiro.setup.SetupFirst
import neiro.story.COVER_TOP
import neiro.story.ChapterInput
import neiro.story.ChapterWork
import neiro.story.FactLine
import neiro.story.GoToIcon
import neiro.story.LineWord
import neiro.story.SeriesFact
import neiro.story.landing
import neiro.story.seriesStart
import neiro.story.text
import neiro.track.Adding
import neiro.track.AutoTracking
import neiro.track.ListStatus
import neiro.track.Logins
import neiro.track.Lookup
import neiro.track.MatchList
import neiro.track.ProgressSent
import neiro.track.ScanNews
import neiro.track.ScanState
import neiro.track.TrackInfoDialogHome
import neiro.track.TrackPopup
import neiro.track.TrackState
import neiro.track.TrackingQuestion
import neiro.track.TrackingQuestionPage
import neiro.track.addsChoices
import neiro.track.progressChoices
import neiro.track.trackersWithLogin
import neiro.ui.SearchField
import neiro.ui.TOAST_WIDTH
import neiro.ui.Toast
import neiro.updates.UpdateDays
import neiro.uploads.ChapterListFilter
import neiro.uploads.ChapterUploads
import org.robolectric.RuntimeEnvironment
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.core.common.preference.TriState
import tachiyomi.domain.history.model.HistoryWithRelations
import tachiyomi.domain.library.model.LibraryDisplayMode
import tachiyomi.domain.library.model.LibrarySort
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.asMangaCover
import tachiyomi.domain.track.model.Track
import tachiyomi.domain.track.model.TrackDate
import tachiyomi.domain.updates.model.UpdatesWithRelations
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.stringResource
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import java.util.Locale
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours

typealias Screen = @Composable () -> Unit

/** What is drawn, by the name it is asked for. A new one is a composable that gets its state from [Shelf]. */
internal val screens: Map<String, Screen> = linkedMapOf(
    "series" to { Series(Shelf.reading, Shelf.READING, Shelf.READ) },
    "series-found" to { Series(Shelf.found, Shelf.FOUND, read = 0) },
    "series-plain" to { Series(Shelf.plain, Shelf.READING, Shelf.READ) },
    "series-long" to { Series(Shelf.long, Shelf.FOUND, read = 0) },
    "series-scrolled" to { Scrolled { Series(Shelf.reading, count = 60, Shelf.READ) } },
    "series-source" to { Series(Shelf.sourceless, Shelf.READING, Shelf.READ, isDownloaded = false) },
    "series-done" to { Series(Shelf.reading, count = 3, read = 3) },
    "series-right" to { AtEnd { Series(Shelf.reading, Shelf.READING, Shelf.READ) } },
    "series-right-scrolled" to { AtEnd { Scrolled { Series(Shelf.reading, count = 60, Shelf.READ) } } },
    "series-right-done" to { AtEnd { Series(Shelf.reading, count = 3, read = 3) } },
    "series-line" to { FactLines() },
    "track" to { Tracks(TrackState.Untracked()) },
    "track-searching" to { Tracks(TrackState.Untracked(lookup = Lookup.Searching)) },
    "track-one" to { Tracks(TrackState.Untracked(lookup = oneFound)) },
    "track-several" to { Tracks(TrackState.Untracked(lookup = Lookup.Several(3))) },
    "track-none" to { Tracks(TrackState.Untracked(lookup = Lookup.NoMatch)) },
    "track-named" to { Tracks(TrackState.Untracked(listOf(2, 1), named = listOf(2))) },
    "track-named-many" to { Tracks(TrackState.Untracked(listOf(2, 1), named = listOf(1, 2, 3, 4, 5, 6, 7, 10))) },
    "track-row-searching" to { Tracks(tracked(2, adding = Adding(isSearching = true), canUndo = true)) },
    "track-row-added" to
        { Tracks(tracked(2, 1, 3, adding = Adding(isSearching = false, listOf(1, 3)), canUndo = true)) },
    "track-row-tracking" to { Tracks(waiting(2, 1, isWorking = true)) },
    "track-row-queued" to { Tracks(waiting(2, 1)) },
    "track-row-first" to { Tracks(waiting(2, 1, 3, 7, isListed = true)) },
    "track-row-tracking-narrow" to { Tracks(waiting(2, 1, 3, 4, 5, 7, 10, isWorking = true)) },
    "track-row-first-narrow" to { Tracks(waiting(2, 1, 3, 4, 5, 7, 10, isListed = true)) },
    "track-row-narrow" to {
        val adding = Adding(isSearching = true)
        Tracks(tracked(2, 1, 3, 4, 7, status = ListStatus.PLAN_TO_READ, adding = adding, canUndo = true))
    },
    "track-row" to { Tracks(tracked(2, 1)) },
    "track-row-score" to { Tracks(tracked(2, 1, 3, 4, 7, 5, points = 8, status = ListStatus.PLAN_TO_READ)) },
    "track-on-list" to { OnList("Kitsu", 20.0) },
    "track-on-list-long" to { OnList("MangaUpdates", 1120.5) },
    "track-on-list-right" to { AtEnd { OnList("Kitsu", 20.0) } },
    "track-same" to { Tracks(TrackState.Untracked(lookup = oneFound), TrackPopup.Same(oneFound.match, listOf(2))) },
    "track-same-long" to
        { Tracks(TrackState.Untracked(lookup = oneFound), TrackPopup.Same(longFound, listOf(1, 2, 7))) },
    "track-same-unasked" to { Same(oneFound.match, listOf(2, 1)) },
    "track-same-long-unasked" to { Same(longFound, listOf(1, 2, 7)) },
    "track-status" to { Tracks(tracked(2, 1, points = 8), TrackPopup.Status(ListStatus.entries.toList())) },
    "track-score" to { Tracks(tracked(2, 1, points = 8), TrackPopup.Score) },
    "track-score-new" to { Tracks(tracked(2, 1), TrackPopup.Score) },
    "track-same-black" to
        { Black { Tracks(TrackState.Untracked(lookup = oneFound), TrackPopup.Same(oneFound.match, listOf(2))) } },
    "track-status-black" to
        { Black { Tracks(tracked(2, 1, points = 8), TrackPopup.Status(ListStatus.entries.toList())) } },
    "track-score-black" to { Black { Tracks(tracked(2, 1, points = 8), TrackPopup.Score) } },
    // On a phone the taps are on Show, which is only to work under the popup that came by itself, and on the title
    "track-score-tapped" to { Tapped(0.3f, 0.83f) { Tracks(tracked(2, 1, points = 8), TrackPopup.Score) } },
    "track-same-tapped" to {
        Tapped(0.3f, 0.875f) {
            val popup = TrackPopup.Same(oneFound.match, listOf(2))
            Tracks(TrackState.Untracked(lookup = oneFound), popup, isUnasked = true)
        }
    },
    "track-status-tapped" to {
        Tapped(0.5f, 0.305f) { Tracks(tracked(2, 1, points = 8), TrackPopup.Status(ListStatus.entries.toList())) }
    },
    "match" to { Sheet { Matches(MatchList.Results.Found(allFound)) } },
    "match-tracker" to { Sheet { Matches(MatchList.Results.Found(allFound), on = 2) } },
    "match-searching" to { Sheet { Matches(MatchList.Results.Searching) } },
    "match-none" to { Sheet { Matches(MatchList.Results.NoMatch) } },
    "match-none-tracker" to { Sheet { Matches(MatchList.Results.NoMatch, on = 2) } },
    "match-silent" to { Sheet { Matches(MatchList.Results.NoAnswer(isUnreached = true)) } },
    "match-failed" to { Sheet { Matches(MatchList.Results.NoAnswer(isUnreached = false)) } },
    "tracking" to { Sheet { Tracking(isFull = true) } },
    "tracking-few" to { Sheet { Tracking(isFull = false) } },
    "tracking-status" to {
        val tracker = tracker(1)
        Sheet { TrackStatusSelector(1, {}, tracker.getStatusList().associateWith(tracker::getStatus), {}, {}) }
    },
    "tracking-chapter" to { Sheet { TrackChapterSelector(14, {}, 0..47, {}, {}) } },
    "tracking-score" to { Sheet { TrackScoreSelector("8", {}, tracker(1).getScoreList(), {}, {}) } },
    "tracking-date" to { Sheet { StartDate(hasTime = false) } },
    "tracking-date-time" to { Sheet { StartDate(hasTime = true) } },
    "tracking-remove" to { Sheet { TrackerRemoveScreen(mangaId = 1, trackOn(1), serviceId = 1) } },
    "opening-50" to { Opening(p = 0.5f) },
    "opening-plain-50" to { Opening(p = 0.5f, hasBanner = false) },
    "setup" to { SetupFirst(onStart = {}, isEmpty = true, apps = emptyList()) },
    "setup-black" to { Black { SetupFirst(onStart = {}, isEmpty = true, apps = emptyList()) } },
    "setup-found" to { SetupFirst(onStart = {}, isEmpty = true, apps = likeApps) },
    "setup-library" to { SetupFirst(onStart = {}, isEmpty = false, apps = emptyList()) },
    "restore-running" to { Restoring(RestoreStage.RUNNING, RestoreProgress(0.42f, minutesLeft = 6)) },
    "restore-begun" to { Restoring(RestoreStage.RUNNING, RestoreProgress()) },
    "restore-done" to { Restoring(RestoreStage.RESTORED) },
    "restore-done-setup" to { Restoring(RestoreStage.RESTORED, isFirst = true) },
    "restore-stopped" to { Restoring(RestoreStage.STOPPED, RestoreProgress(0.42f)) },
    "restore-failed" to {
        Restoring(RestoreStage.STOPPED, RestoreProgress(0.42f), "Backup file is corrupted: unexpected end of the file")
    },
    "restore-from" to { RestoreFrom(RestoreFromState(likeApps)) },
    "restore-from-backups" to {
        val made = { days: Int, time: LocalTime -> LocalDate.now().minusDays(days.toLong()).atTime(time) }
        val backups = listOf(
            made(0, LocalTime.of(10, 24)),
            made(1, LocalTime.of(22, 24)),
            made(1, LocalTime.of(10, 23)),
            made(60, LocalTime.of(22, 23)),
        ).mapIndexed { at, it -> FoundBackup("$at", it, likeApps[at / 3].id) }
        RestoreFrom(RestoreFromState(likeApps, likeApps[0].id, backups, backups[0], count = 1498))
    },
    "restore-from-none" to { RestoreFrom(RestoreFromState(likeApps.take(1), likeApps[0].id)) },
    "home" to { Tab(HomeRoute) { Home() } },
    "home-one" to { Tab(HomeRoute) { Home(homeReading.take(1)) } },
    "home-done" to { Tab(HomeRoute) { Home(homeReading.takeLast(1)) } },
    "home-no-next" to { Tab(HomeRoute) { Home(tryNext = emptyList()) } },
    "home-waiting" to { Tab(HomeRoute) { Home(tryNext = null) } },
    "home-unread" to { Tab(HomeRoute) { Home(emptyList()) } },
    "home-long" to { Tab(HomeRoute) { Home(listOf(homeReading[1].copy(title = Shelf.long.title)) + homeReading) } },
    "home-tray" to { Tab(HomeRoute) { TrayAtHome(Shelf.reading, TryNextSeries.Reason.Stopped(14.0)) } },
    "home-tray-new" to { Tab(HomeRoute) { TrayAtHome(Shelf.found, TryNextSeries.Reason.NotStarted(Shelf.FOUND)) } },
    "library" to { Tab(TopLevelRoute.Library) { Library(LibraryDisplayMode.ComfortableGrid) } },
    "library-covers" to { Tab(TopLevelRoute.Library) { Library(LibraryDisplayMode.CompactGrid) } },
    "library-list" to { Tab(TopLevelRoute.Library) { Library(LibraryDisplayMode.List) } },
    "library-opened" to { Locked(open = true) { Tab(TopLevelRoute.Library) { Library(LibraryDisplayMode.List) } } },
    "library-opened-side" to {
        AtSide { Locked(open = true) { Tab(TopLevelRoute.Library) { Library(LibraryDisplayMode.List) } } }
    },
    "library-empty" to { Tab(TopLevelRoute.Library) { Library(LibraryDisplayMode.ComfortableGrid, emptyList()) } },
    "library-display" to {
        OverLibrary {
            Column(Modifier.verticalScroll(rememberScrollState(Int.MAX_VALUE))) {
                DisplayPage(metroViewModel<LibrarySettingsViewModel>())
            }
        }
    },
    "categories-alone" to { Locked(open = false) { OverLibrary { Categories() } } },
    "categories-opened" to { Locked(open = true) { OverLibrary { Categories() } } },
    "updates" to { Tab(TopLevelRoute.Updates) { Updates() } },
    "history" to { Tab(TopLevelRoute.History) { History(message = null) } },
    "browse" to { Tab(TopLevelRoute.Browse) { Browse(selected = null) } },
    "browse-all" to { Tab(TopLevelRoute.Browse) { Browse(selected = null, state = Shelf.browseAll) } },
    "browse-updates" to { Tab(TopLevelRoute.Browse) { Browse(UPDATES) } },
    "browse-updating" to { Tab(TopLevelRoute.Browse) { Browse(UPDATES, Shelf.browseUpdating) } },
    "browse-sources" to { Tab(TopLevelRoute.Browse) { GetSources(Shelf.browseStores) } },
    "browse-sources-all" to { Tab(TopLevelRoute.Browse) { GetSources(Shelf.browseStoresAll) } },
    "browse-languages" to { Sheet({ Browse(selected = null) }) { Languages(Shelf.browseLanguages) } },
    "browse-languages-all" to {
        Sheet({ Browse(selected = null, state = Shelf.browseAll) }) { Languages(Shelf.browseAll) }
    },
    "browse-search" to { Tab(TopLevelRoute.Browse) { BrowseSearch("book", Shelf.browse) } },
    "browse-search-none" to { Tab(TopLevelRoute.Browse) { BrowseSearch("harbour", Shelf.browse) } },
    "browse-search-fresh" to {
        val fresh = Shelf.browseStores.copy(stores = emptyList(), offers = emptyList(), browsableOffers = emptyList())
        Tab(TopLevelRoute.Browse) { BrowseSearch("nightjar", fresh) }
    },
    "browse-search-disabled" to {
        val disabled = Shelf.browse.copy(
            hasSources = false,
            installed =
            Shelf.browse.installed - Shelf.browse.loaded.values,
        )
        Tab(TopLevelRoute.Browse) { BrowseSearch("nightjar", disabled) }
    },
    "browse-search-stores" to { Tab(TopLevelRoute.Browse) { BrowseSearch("harbour", Shelf.browseStores) } },
    "history-scanning" to { Tab(TopLevelRoute.History, scan(scanning)) { History(message = null) } },
    "history-scan-waits" to { Tab(TopLevelRoute.History, scan(scanWaits)) { History(message = null) } },
    "history-scanned" to { Tab(TopLevelRoute.History, scan(scanned)) { History(message = null) } },
    "history-scanning-side" to { AtSide { Tab(TopLevelRoute.History, scan(scanning)) { History(message = null) } } },
    "home-tracking" to { Tab(HomeRoute, Need.Tracking) { Home() } },
    "home-sources" to { Tab(HomeRoute, Need.Missing(listOf(1, 2, 3, 4))) { Home() } },
    "home-logged-out" to { Tab(HomeRoute, loggedOut) { Home() } },
    "history-unlinked" to { Tab(TopLevelRoute.History, Need.Unlinked(87)) { History(message = null) } },
    "queue" to { Queue(QueueStatus.Running) },
    "queue-waiting" to { Queue(QueueStatus.Waiting(QueueWait.WIFI)) },
    "queue-paused" to { Queue(QueueStatus.Paused, hasFailed = false) },
    "queue-failed" to { Queue(QueueStatus.Failed, hasQueued = false) },
    "queue-lines" to { QueueLines() },
    "more" to { Tab(TopLevelRoute.More) { More() } },
    "snackbar" to { Tab(TopLevelRoute.History) { History("Marked 128 chapters of 12 series as read", "Undo") } },
    "toasts" to { Toasts() },
    "settings" to { SettingsMainScreen.Content() },
    "settings-neiro" to { NeiroSettingsScreen.Content() },
    "settings-appearance" to { AppearanceScreen.Content() },
    "settings-appearance-scrolled" to { Scrolled { AppearanceScreen.Content() } },
    "settings-tracking" to { Answered { SettingsTrackingScreen.Content() } },
    "settings-tracking-new" to { LoggedIn(listOf(1, 2)) { SettingsTrackingScreen.Content() } },
    "settings-tracking-one" to { TrackingPage(oneTracker) },
    "settings-tracking-many" to { TrackingPage(manyTrackers) },
    "settings-tracking-off" to { TrackingPage(trackingOff) },
    "settings-tracking-none" to { TrackingPage(noTracker) },
    "settings-tracking-auto" to { TrackingDialog(MR.strings.neiro_tracking_auto, addsChoices(), true) },
    "settings-tracking-progress" to {
        TrackingDialog(MR.strings.neiro_tracking_progress, progressChoices(ProgressSent.ALWAYS), ProgressSent.ALWAYS)
    },
    "question-mangabaka" to { Question(TrackingQuestion.MangaBaka) },
    "question-mangabaka-black" to { Black { Question(TrackingQuestion.MangaBaka) } },
    "question-library" to { Library(count = 52) },
    "question-library-black" to { Black { Library(count = 52) } },
    "question-library-one" to { Library(count = 1) },
    "question-library-long" to { Library(count = 1, series = listOf(Shelf.long)) },
    "question-library-three" to { Library(count = 3, series = listOf(Shelf.reading, Shelf.long, Shelf.series(4))) },
    "question-library-many" to { Library(count = 1238, names = listOf("MyAnimeList", "Anime-Planet")) },
    "question-library-still" to { Library(count = 52, goesOn = false) },
    "question-library-none" to { Library(count = 0) },
    "question-library-uncounted" to { Library(count = null) },
    "unclear" to { Sheet(maxWidth = unclearWidth()) { UnclearAsked() } },
    "unclear-three" to { Sheet(maxWidth = unclearWidth()) { UnclearThree() } },
    "unclear-dates" to { Sheet(maxWidth = unclearWidth()) { UnclearDates() } },
    "unclear-loading" to { Sheet(maxWidth = unclearWidth()) { UnclearLoading() } },
    "unclear-offline" to { Sheet(maxWidth = unclearWidth()) { UnclearOffline() } },
    "unclear-unread" to { Sheet(maxWidth = unclearWidth()) { UnclearUnread() } },
    "unclear-long" to { Sheet(maxWidth = unclearWidth()) { UnclearLong() } },
    "unclear-one" to { Sheet(maxWidth = unclearWidth()) { UnclearOne() } },
    "unclear-row" to { UnclearRows(isBusy = false) },
    "unclear-row-selecting" to { UnclearRows(isBusy = true) },
    "reader" to { Reader() },
    "edit" to { Sheet { Editor("MAIN") } },
    "edit-edited" to { Sheet { Editor("MAIN", isEdited = true) } },
    "edit-row" to { Sheet { EditorInARow("MAIN") } },
    "edit-long" to { Sheet { EditorLong() } },
    "edit-names" to { Sheet { EditorNames() } },
    "edit-blank" to { Sheet { EditorBlank("MAIN") } },
    "edit-more" to { Sheet { Editor("MORE") } },
    "edit-more-edited" to { Sheet { Editor("MORE", isEdited = true) } },
    "edit-more-row" to { Sheet { EditorInARow("MORE") } },
    "edit-more-blank" to { Sheet { EditorBlank("MORE") } },
    "edit-tags" to { Sheet { Editor("TAGS") } },
    "edit-tags-edited" to { Sheet { Editor("TAGS", isEdited = true) } },
    "edit-tags-many" to { Sheet { EditorManyTags() } },
    "edit-titles" to { Sheet { Editor("TITLES", isEdited = true) } },
    "edit-links" to { Sheet { Editor("LINKS", isEdited = true) } },
    "edit-info" to { Sheet { Editor("INFO", isEdited = true) } },
    "edit-language" to { Sheet { Editor("ORIGINAL_LANGUAGE", isEdited = true) } },
    "edit-load-loading" to { Sheet { EditorLoading() } },
    "edit-load-filled" to { Sheet { EditorFilled("MAIN") } },
    "edit-load-filled-more" to { Sheet { EditorFilled("MORE") } },
    "edit-load-offered" to { Sheet { EditorOffered("MAIN") } },
    "edit-load-offered-more" to { Sheet { EditorOffered("MORE") } },
    "edit-load-tags" to { Sheet { EditorOffered("TAGS") } },
    "edit-load-titles" to { Sheet { EditorOffered("TITLES") } },
    "edit-load-links" to { Sheet { EditorOffered("LINKS") } },
    "edit-load-language" to { Sheet { EditorOffered("ORIGINAL_LANGUAGE") } },
    "edit-load-rows" to { Sheet { EditorOffers() } },
    "edit-load-unlinked" to { Sheet { EditorUnlinked() } },
    "edit-load-search" to { Sheet { EditorSearch(isFound = true) } },
    "edit-load-search-none" to { Sheet { EditorSearch(isFound = false) } },
    "edit-load-offline" to { Sheet { EditorFailed(isOffline = true) } },
    "edit-load-failed" to { Sheet { EditorFailed(isOffline = false) } },
    "edit-load-not-found" to { Sheet { EditorNotFound() } },
    "edit-load-row" to { Sheet { EditorNextLoading() } },
    "edit-covers" to { Sheet { EditorPictures(PictureKind.COVER) } },
    "edit-covers-loading" to { Sheet { EditorPictures(PictureKind.COVER, isLoading = true) } },
    "edit-banners" to { Sheet { EditorPictures(PictureKind.BANNER) } },
    *trackPages,
    "check" to { Check("harbour.example", isFound = true) },
    "check-long" to { Check("a-very-long-name-of-a-site-that-goes-on.example.invalid", isFound = true) },
    "check-unfound" to { Check("harbour.example", isFound = false) },
    "check-full" to { CheckInFull() },
    "check-source" to { CheckOfSource(isFound = true) },
    "check-source-unfound" to { CheckOfSource(isFound = false) },
    "check-source-silent" to { CheckOfSourceRuns() },
    "check-rows" to { CheckRows() },
    "check-message" to { CheckSaid(setOf("harbour.example")) { History(message = null) } },
    "check-message-sites" to { CheckSaid(setOf("a", "b", "c")) { History("Marked 128 chapters as read", "Undo") } },
    "check-message-series" to { CheckSaidOnSeries("harbour.example") },
    "check-reader" to { CheckInReader(isFound = true) },
    "check-reader-unfound" to { CheckInReader(isFound = false) },
    "check-reader-silent" to { CheckInReaderRuns() },
    "check-reader-message" to { CheckSaidInReader("harbour.example") },
)

/** [content] in the sheet it has in the app, which opens it in a window of its own. */
@Composable
private fun Sheet(behind: Screen = { Reading() }, maxWidth: Dp = 460.dp, content: @Composable ColumnScope.() -> Unit) {
    val isTablet = isTabletUi()
    val shape = MaterialTheme.shapes.extraLarge
    behind()
    Box(
        Modifier.fillMaxSize().background(BottomSheetDefaults.ScrimColor).windowInsetsPadding(WindowInsets.statusBars),
        contentAlignment = if (isTablet) Alignment.Center else Alignment.BottomCenter,
    ) {
        Surface(
            modifier = Modifier.widthIn(max = maxWidth).padding(vertical = if (isTablet) 16.dp else 0.dp),
            shape = if (isTablet) shape else shape.copy(bottomStart = ZeroCornerSize, bottomEnd = ZeroCornerSize),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Column(Modifier.windowInsetsPadding(WindowInsets.navigationBars)) {
                if (!isTablet) lookSheetTop()
                content()
            }
        }
    }
}

@Composable
private fun OverLibrary(content: Screen) = Sheet({ Library(LibraryDisplayMode.ComfortableGrid) }) { content() }

/** The first category locked, the others hidden, all [open]; or all hidden. */
@Composable
private fun Locked(open: Boolean, content: Screen) {
    val locks = ViewLocks.instance
    val ids = Shelf.categories.map { it.id }
    DisposableEffect(Unit) {
        runBlocking { ids.forEach { locks.set(it, if (open && it == 1L) ViewLock.Locked else ViewLock.Hidden) } }
        if (open) ids.forEach(locks::opened)
        onDispose {
            locks.relock()
            runBlocking { ids.forEach { locks.set(it, null) } }
        }
    }
    content()
}

@Composable
private fun Categories() = Column {
    Text(
        text = stringResource(MR.strings.categories),
        modifier = Modifier.padding(horizontal = 24.dp),
        style = MaterialTheme.typography.headlineSmall,
    )
    AllViewsList {}
}

private fun tracker(id: Long): Tracker = RuntimeEnvironment.getApplication().appGraph.trackerManager.get(id)!!

private fun trackOn(id: Long, title: String = Shelf.reading.title) = Track(
    id = id,
    mangaId = Shelf.reading.id,
    trackerId = id,
    remoteId = id,
    libraryId = null,
    title = title,
    lastReadVolume = 0.0,
    lastReadChapter = 14.0,
    totalVolumes = 0,
    totalChapters = 47,
    status = 1,
    score = 8.0,
    remoteUrl = "https://neiro.invalid/$id",
    startDate = TrackDate.Moment(Shelf.now - 24.days),
    finishDate = null,
    private = false,
)

/** The day a tracker has, with its time on one that keeps it. */
@Composable
private fun StartDate(hasTime: Boolean) = TrackDateSelector(
    title = "Start date",
    datePickerState = rememberDatePickerState(initialSelectedDateMillis = Shelf.now.toEpochMilliseconds()),
    timePickerState = if (hasTime) rememberTimePickerState(9, 30, is24Hour = false) else null,
    formattedDate = "12/30/26",
    formattedTime = "9:30 AM",
    canConfirm = true,
    onConfirm = {},
    onRemove = {},
    onDismissRequest = {},
)

/** Every kind of tracker, or one alone beside one the series isn't on. */
@Composable
private fun Tracking(isFull: Boolean) {
    val items = listOf(
        TrackItem(trackOn(1), tracker(1)),
        // Its own long names for its lists, no dates, no end in sight, a name in another script
        TrackItem(trackOn(7, "海底二万里").copy(totalChapters = 0, score = 0.0), tracker(7)),
        TrackItem(trackOn(2, Shelf.long.title).copy(status = 5, score = 85.0, private = true), tracker(2)),
        // Binds by itself, without a score
        TrackItem(trackOn(6).copy(status = 2), tracker(6)),
        TrackItem(null, tracker(3)),
    )
    TrackInfoDialogHome(
        trackItems = if (isFull) items else listOf(items.first(), items.last()),
        dateFormat = UiPreferences.dateFormat("", LocalLocale.current.platformLocale),
        onStatusClick = {},
        onChapterClick = {},
        onScoreClick = {},
        onStartDateEdit = {},
        onEndDateEdit = {},
        onNewSearch = {},
        onOpenInBrowser = {},
        onRemoved = {},
        onCopyLink = {},
        onTogglePrivate = {},
        matched = setOf(2, 7),
    )
}

/** [content] as [tab], with the app's bar and Home's words. */
@Composable
internal fun Tab(tab: TopLevelRoute, need: Need? = null, content: Screen) {
    val bar = HomeTabs.parse("")
    HomeLayout(
        tabNavigator = rememberNavigator(tab),
        tabs = bar,
        words = HomeTabs.words(bar),
        mark = { if (it == TopLevelRoute.Browse) TabMark(3, "3") else null },
        need = need,
    ) { if (it == tab) content() }
}

@Composable
private fun Question(question: TrackingQuestion) = TrackingQuestionPage(question) {}

/** The question about the library with [count] series in it, null before they are counted. */
@Composable
private fun Library(
    count: Int?,
    names: List<String> = listOf("AniList"),
    goesOn: Boolean = true,
    series: List<Manga> = (0..11).map(Shelf::series),
) = Question(TrackingQuestion.Library(names, goesOn, count?.let { AutoTracking.Found(it, series.take(it)) }))

/** On pure black, where it is dark. */
@Composable
private fun Black(content: Screen) = TachiyomiTheme(amoled = true, content = content)

/** After a tap this far across and down the screen. */
@Composable
private fun Tapped(across: Float, down: Float, content: Screen) {
    val view = LocalView.current
    Box {
        content()
        Later {
            val now = SystemClock.uptimeMillis()
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val event = MotionEvent.obtain(now, now, action, view.width * across, view.height * down, 0)
                view.dispatchTouchEvent(event)
                event.recycle()
            }
        }
    }
}

/** Logged in to two trackers, with a yes to both questions. */
@Composable
private fun Answered(content: Screen) = LoggedIn(listOf(1, 2)) {
    val preferences = PreferenceManager.getDefaultSharedPreferences(LocalContext.current)
    remember {
        preferences.edit().putString("pref_neiro_track_library", """{"1":true,"2":true}""")
            .putBoolean("pref_neiro_match_mangabaka", true).commit()
    }
    DisposableEffect(Unit) {
        onDispose {
            preferences.edit().remove("pref_neiro_track_library").remove("pref_neiro_match_mangabaka").commit()
        }
    }
    content()
}

private val loggedOut =
    Need.LoggedOut(listOf("AniList", "Kitsu").mapIndexed { at, name -> Logins.Lost(at + 2L, name, isPutOff = false) })
private val scanning = ScanState.Running(31, 89)
private val scanWaits = ScanState.Running(31, 89, ScanState.Wait.Connection)
private val scanned = ScanState.Over(tracked = 24, ready = 0, toCheck = 12)

private fun scan(state: ScanState) = Need.Scan(ScanNews(state, Shelf.library.first().libraryManga.manga.asMangaCover()))

private val likeApps = listOf("app.mihon" to "Mihon", "app.komikku" to "Komikku").map { (id, name) ->
    LikeApp(id, name, Drawn.picture("https://neiro.invalid/icon/$id").asImageBitmap())
}

@Composable
private fun Restoring(
    stage: RestoreStage,
    progress: RestoreProgress = RestoreProgress(1f),
    reason: String? = null,
    isFirst: Boolean = false,
) = RestorePage(
    stage = stage,
    progress = progress,
    made = LocalDate.now().minusDays(1).atTime(22, 24),
    series = if (stage == RestoreStage.RESTORED) 1498 else 620,
    reason = reason,
    needs = listOf(Need.NotRestored(3), Need.Missing(listOf(1, 2, 3, 4))),
    loggedOut = trackersWithLogin().filter { it.tracker.id in listOf(2L, 3L) },
    offered = "Mihon",
    isFirst = isFirst,
    actions = RestoreActions({}, {}, {}, {}),
)

@Composable
private fun RestoreFrom(state: RestoreFromState) =
    RestoreFromContent(state, isChecking = false, RestoreFromActions({}, {}, {}, {}, {}, {}))

@Composable
internal fun Reading() = Series(Shelf.reading, Shelf.READING, Shelf.READ)

@Composable
internal fun Series(manga: Manga, count: Int, read: Int, isDownloaded: Boolean = true) {
    val chapters = remember {
        Shelf.chapters(manga, count, read, downloaded = if (isDownloaded) read..read + 3 else IntRange.EMPTY)
    }
    val groups = chapters.flatMap { it.chapter.scanlators }.toSet()
    val state = remember {
        MangaViewModel.State.Success(
            manga = manga,
            source = Shelf.source,
            sourceName = Shelf.source.name,
            isFromSource = false,
            chapters = chapters,
            availableScanlators = groups,
            excludedScanlators = emptySet(),
            listFilter = ChapterListFilter.Settings(
                hiddenLanguages = emptySet(),
                mode = ChapterUploads.Mode.ALL_UPLOADS,
                order = emptyList(),
                keptUrls = emptySet(),
            ),
        )
    }
    val work = remember {
        val input = ChapterInput(
            state = state,
            stand = null,
            kept = emptyMap(),
            fromPlace = true,
            locale = Locale.getDefault(),
        )
        runBlocking { ChapterWork.Worker { _, _ -> chapters.map { it.chapter } }.work(input) }
    }
    val sheet = ChapterSheetState(
        unread = TriState.DISABLED,
        downloaded = TriState.DISABLED,
        downloadedLocked = false,
        bookmarked = TriState.DISABLED,
        languages = emptyList(),
        hiddenLanguages = emptySet(),
        groups = GroupsSummary(ChapterUploads.Mode.ALL_UPLOADS, groups.size, groups.size),
        groupRows = groups.toList(),
        hiddenGroups = emptySet(),
        groupsOwnChoice = false,
        sorting = Manga.CHAPTER_SORTING_SOURCE,
        sortDescending = true,
        fromPlace = true,
        displayMode = Manga.CHAPTER_DISPLAY_NAME,
        languageDisplay = ChapterLanguageDisplay.NAME,
        thumbnails = false,
        work = work,
    )
    val noActions = ChapterSheetActions(
        {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, { _, _ -> }, { _, _ -> }, {}, {}, {}, {}, {}, {}, {}, {}, {},
    )
    MangaScreen(
        state = state,
        snackbarHostState = remember { SnackbarHostState() },
        nextUpdate = manga.nextUpdate,
        isTabletUi = hasColumns(),
        chapterSwipeStartAction = LibraryPreferences.ChapterSwipeAction.Disabled,
        chapterSwipeEndAction = LibraryPreferences.ChapterSwipeAction.Disabled,
        navigateUp = {},
        onChapterClicked = {},
        onDownloadChapter = { _, _ -> },
        downloadProgressProvider = { 0 },
        onAddToLibraryClicked = {},
        onWebViewClicked = {},
        onWebViewLongClicked = {},
        onTrackingClicked = {},
        onTagSearch = {},
        onFilterButtonClicked = {},
        chapterSheet = sheet to noActions,
        onRefresh = {},
        onContinueReading = {},
        onSearch = { _, _ -> },
        onCoverClicked = {},
        onShareClicked = {},
        onDownloadActionClicked = {},
        onEditCategoryClicked = {},
        onEditDetailsClicked = {},
        onEditFetchIntervalClicked = {},
        onMigrateClicked = {},
        onEditNotesClicked = {},
        onMultiBookmarkClicked = { _, _ -> },
        onMultiMarkAsReadClicked = { _, _ -> },
        onMarkPreviousAsReadClicked = {},
        onMultiDeleteClicked = {},
        onChapterSwipe = { _, _ -> },
        onChapterSelected = { _, _, _ -> },
        onAllChapterSelected = {},
        onInvertSelection = {},
    )
}

/** A series [p] of the way out of the library, without what flies with it. */
@Composable
private fun Opening(p: Float, hasBanner: Boolean = true) {
    val part = appLook.opening()
    val color = lookColors.mid
    val cover = landing(seriesStart(isAtEnd = false))
    val foot = with(LocalDensity.current) { (clockHeight() + COVER_TOP + appLook.headerPicture).toPx() }
    val hasColumns = hasColumns()
    fun DrawScope.places() = OpeningPlaces(
        from = coverNear(center)?.place(),
        cover = cover,
        bannerFoot = foot,
        hasBanner = hasBanner,
        hasColumns = hasColumns,
        color = color,
    )
    Box(Modifier.drawWithContent { with(part) { list(p, places()) { this@drawWithContent.drawContent() } } }) {
        Tab(TopLevelRoute.Library) { Library(LibraryDisplayMode.ComfortableGrid) }
    }
    Box(Modifier.drawWithContent { with(part) { page(p, places()) { this@drawWithContent.drawContent() } } }) {
        Series(if (hasBanner) Shelf.reading else Shelf.plain, Shelf.READING, Shelf.READ)
    }
}

/** The cover in a list that is nearest to [at]. */
private fun coverNear(at: Offset) = CoverNode.all.filter { it.place() != null }
    .minByOrNull { (it.place()!!.center - at).getDistanceSquared() }

/** [content] with a series at the end and its chapters first. */
@Composable
private fun AtEnd(content: Screen) {
    val seriesAtEnd = HomePreferences.instance.seriesAtEnd
    remember { seriesAtEnd.set(true) }
    DisposableEffect(Unit) { onDispose { seriesAtEnd.delete() } }
    content()
}

/** [content] with the places and the categories at the side of a wide window. */
@Composable
private fun AtSide(content: Screen) {
    val tabsAtSide = HomePreferences.instance.tabsAtSide
    remember { tabsAtSide.set(true) }
    DisposableEffect(Unit) { onDispose { tabsAtSide.delete() } }
    content()
}

/** [content] after a finger has gone up a third of it, beside a series' cover where there is room for two sides. */
@Composable
private fun Scrolled(content: Screen) {
    val view = LocalView.current
    val atEnd = HomePreferences.instance.seriesAtEnd.get()
    val x = if ((LocalLayoutDirection.current == LayoutDirection.Ltr) != atEnd) 0.6f else 0.4f
    LaunchedEffect(view) {
        repeat(5) { withFrameNanos {} }
        val began = SystemClock.uptimeMillis()
        fun touch(action: Int, y: Float) {
            val now = SystemClock.uptimeMillis()
            val event = MotionEvent.obtain(began, now, action, view.width * x, view.height * y, 0)
            view.dispatchTouchEvent(event)
            event.recycle()
        }
        touch(MotionEvent.ACTION_DOWN, 0.75f)
        repeat(10) {
            withFrameNanos {}
            touch(MotionEvent.ACTION_MOVE, 0.72f - it * 0.03f)
        }
        // Held for a moment, so it stops there
        repeat(10) {
            withFrameNanos {}
            touch(MotionEvent.ACTION_MOVE, 0.45f)
        }
        touch(MotionEvent.ACTION_UP, 0.45f)
    }
    content()
}

/** The line over the chapters for each place a series can be at. */
@Composable
private fun FactLines() = Surface(Modifier.fillMaxSize()) {
    Column(Modifier.padding(top = clockHeight())) {
        FactLineOf(SeriesFact.Chapters(48))
        FactLineOf(SeriesFact.Unread(10), isFiltered = true)
        FactLineOf(SeriesFact.Next("Wednesday"))
        FactLineOf(SeriesFact.Chapters(1), isLong = false)
        FactLineOf(SeriesFact.Unread(1_204), enabled = false)
        FactLineOf(null)
        FactLineOf(SeriesFact.Unread(10), sort = "Sortierung")
    }
}

@Composable
private fun FactLineOf(
    fact: SeriesFact?,
    isLong: Boolean = true,
    isFiltered: Boolean = false,
    enabled: Boolean = true,
    sort: String = stringResource(MR.strings.action_sort),
) = FactLine(fact?.text().orEmpty()) {
    if (isLong) GoToIcon(enabled) {}
    LineWord(sort, state = "", enabled = enabled) {}
    val filter = stringResource(MR.strings.action_filter)
    LineWord(filter, state = "", if (isFiltered) lookColors.accent else lookColors.ink, enabled) {}
}

/** Those made to fit a phone without scrolling. */
internal val pages: Set<String> = screens.keys.filter { it.startsWith("home") }.toSet()

/** Those a phone on its side has little room for: what opens over a page, and the question with covers. */
internal val turned =
    setOf(
        "track-same",
        "track-same-long",
        "track-status",
        "track-score",
        "question-library",
        "unclear",
        "unclear-three",
        "check-source",
        "check-source-silent",
        "check-reader",
        "check-reader-unfound",
        "check-reader-silent",
    )

/** Those with fields beside each other. */
internal val uneven = setOf("edit", "edit-names", "edit-more-edited")

/** Series being read, the first left on a page, then one with a break, one with nothing left. */
private val homeReading =
    (0..7).map { at ->
        val series = Shelf.series(at)
        val chapter = series.id * 1_000 + 15
        HomeSeries(
            mangaId = series.id,
            key = SeriesKey(series.source, series.url),
            title = series.title,
            cover = series.asMangaCover(),
            chapterId = chapter,
            chapterNumber = 15.0,
            chapterName = "Chapter 15: The Shifting Reef",
            page = if (at % 2 == 0) savedPage(series.id, chapter) else null,
            pageShape = if (at % 2 == 0) 2 / 3f else null,
            lastNumber = 14.0,
            left = 9 - at,
            minutes = 6,
            away = if (at == 2) Away(5, Away.Unit.entries.last()) else null,
            newCount = at % 3,
            isUpToDate = at == 7,
            expected = if (at == 7) (Shelf.now + 2.days).toLocalDateTime(TimeZone.UTC).date else null,
        )
    }

private fun savedPage(manga: Long, chapter: Long): SavedPage {
    val file = File(System.getProperty("java.io.tmpdir"), "neiro-page-$manga.webp")
    val picture = Drawn.picture("https://neiro.invalid/page/0")
    file.outputStream().use { picture.compress(Bitmap.CompressFormat.WEBP_LOSSY, 90, it) }
    PageImages.keep(8)
    PageImages.put(file, picture)
    return SavedPage(manga, chapter, share = 0.4, page = 11, top = null, PageCrop.FULL, file, savedAt = 0)
}

private fun waiting(series: Manga, reason: TryNextSeries.Reason) =
    TryNextSeries(series.id, SeriesKey(series.source, series.url), series.title, series.asMangaCover(), reason)

private val homeNext = (13..20).map { at ->
    val reason = if (at % 2 == 0) TryNextSeries.Reason.NotStarted(at * 7) else TryNextSeries.Reason.Stopped(at * 1.0)
    waiting(Shelf.series(at), reason)
}

/** Try next with [series] first in it, tapped. */
@Composable
private fun TrayAtHome(series: Manga, reason: TryNextSeries.Reason) {
    val view = LocalView.current
    Home(tryNext = remember { listOf(waiting(series, reason)) + homeNext })
    Later {
        (view as RootForTest).semanticsOwner.getAllSemanticsNodes(mergingEnabled = true).last { node ->
            node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it.startsWith(series.title) }
        }.config[SemanticsActions.OnClick].action!!()
    }
}

@Composable
private fun Home(reading: List<HomeSeries> = homeReading, tryNext: List<TryNextSeries>? = homeNext) =
    Scaffold { padding ->
        HomePage(
            content = remember(reading) { HomeContent(reading, complete = true) },
            alsoNew = remember {
                MutableStateFlow(
                    (8..12).map { at ->
                        val series = Shelf.series(at)
                        val numbers = 20.0..20.0 + at % 3
                        NewSeries(
                            series.id,
                            series.title,
                            series.asMangaCover(),
                            1 + at % 3,
                            0,
                            numbers,
                            Shelf.now - at.hours,
                        )
                    },
                )
            },
            scroll = LocalHomeWords.current?.scroll ?: rememberScrollState(),
            padding = padding,
            actions = remember { HomeActions({ _, _ -> }, {}, {}, {}, {}, {}) },
            onUpdate = {},
            tryNext = tryNext,
            tryNextActions = remember { TryNextActions({}, {}, {}, {}) },
            added = remember { emptyFlow() },
            onAdded = {},
        )
    }

@Composable
private fun Library(mode: LibraryDisplayMode, library: List<LibraryItem> = Shelf.library) {
    val views = remember {
        val all = listOf(LibraryViews.all(LibrarySort.default)) + Shelf.categories
        LibraryViews.instance.build(
            all.associateWith { view -> library.filter { view.id in it.libraryManga.categories }.map { it.id } },
            all,
        )
    }
    val scope = rememberCoroutineScope()
    val preferences = remember { InMemoryPreferenceStore() }
    val display = remember {
        val preference = preferences.getObjectFromString("mode", mode, { "" }, { mode })
        preference.asState(scope)
    }
    val columns: PreferenceMutableState<Int> = remember { preferences.getInt("columns", 0).asState(scope) }
    Scaffold { padding ->
        LibraryContent(
            categories = views.keys.toList(),
            searchQuery = null,
            selection = emptySet(),
            contentPadding = padding,
            currentPage = 0,
            hasActiveFilters = false,
            showPageTabs = true,
            onChangeCurrentPage = {},
            onClickManga = {},
            onContinueReadingClicked = {},
            onToggleSelection = { _, _ -> },
            onToggleRangeSelection = { _, _ -> },
            onRefresh = { false },
            onGlobalSearchClicked = {},
            getItemCountForCategory = { views[it]?.size },
            getDisplayMode = { display },
            getColumnsForOrientation = { columns },
            getItemsForCategory = { view -> library.filter { it.id in views[view].orEmpty() } },
            isLibraryEmpty = library.isEmpty(),
        )
    }
}

@Composable
private fun Updates() = UpdateScreen(
    state = remember {
        UpdatesViewModel.State(
            isLoading = false,
            items = Shelf.library.take(9).flatMapIndexed { at, item ->
                Shelf.chapters(item.libraryManga.manga, count = 30, read = 28).take(1 + at % 3).map { (chapter) ->
                    val manga = item.libraryManga.manga
                    val update = UpdatesWithRelations(
                        mangaId = manga.id,
                        mangaTitle = manga.title,
                        chapterId = chapter.id,
                        chapterName = chapter.name,
                        scanlator = chapter.scanlator,
                        chapterUrl = chapter.url,
                        read = at == 4,
                        bookmark = chapter.bookmark,
                        lastPageRead = if (at == 3) 7 else 0,
                        sourceId = manga.source,
                        dateFetch = Shelf.now - (at * 9).hours,
                        coverData = manga.asMangaCover(),
                    )
                    UpdatesItem(update, { Download.State.NOT_DOWNLOADED }, { 0 })
                }
            },
        ).let { it.copy(days = UpdateDays.of(it.items, bySeries = true)) }
    },
    snackbarHostState = remember { SnackbarHostState() },
    lastUpdated = (Shelf.now - 2.hours).toEpochMilliseconds(),
    onClickCover = {},
    onSelectAll = {},
    onInvertSelection = {},
    onCalendarClicked = {},
    onUpdateLibrary = { false },
    onDownloadChapter = { _, _ -> },
    onMultiBookmarkClicked = { _, _ -> },
    onMultiMarkAsReadClicked = { _, _ -> },
    onMultiDeleteClicked = {},
    onUpdateSelected = { _, _, _ -> },
    onOpenChapter = {},
    onFilterClicked = {},
    hasActiveFilters = false,
)

@Composable
private fun Browse(selected: String?, state: BrowseHomeState = Shelf.browse) = Scaffold { padding ->
    Column(Modifier.padding(padding)) {
        SearchField(
            query = "",
            onQueryChange = {},
            placeholder = stringResource(MR.strings.neiro_browse_search_hint),
            menu = emptyList(),
            focusRequester = remember { FocusRequester() },
        )
        BrowseHomeContent(
            state = state.copy(chosen = selected),
            selected = selected,
            actions = remember { BrowseActions({}, {}, {}, {}, {}, {}) },
            onSelect = {},
            onHideLanguage = {},
            onAddLanguage = {},
            onOpenDisabled = {},
            onGetSources = {},
            contentPadding = PaddingValues(),
        )
    }
}

@Composable
private fun BrowseSearch(query: String, state: BrowseHomeState) = Scaffold { padding ->
    Column(Modifier.padding(padding)) {
        SearchField(
            query = query,
            onQueryChange = {},
            placeholder = stringResource(MR.strings.neiro_browse_search_hint),
            menu = emptyList(),
            focusRequester = remember { FocusRequester() },
        )
        BrowseSearchContent(
            query = query,
            state = state,
            titleSearch = metroViewModel(),
            askTitleSearch = true,
            onSearchTitles = {},
            onOpenDisabled = {},
            onGetSources = {},
            actions = remember { BrowseActions({}, {}, {}, {}, {}, {}) },
            onToggleStore = {},
            contentPadding = PaddingValues(),
        )
    }
}

@Composable
private fun GetSources(state: BrowseHomeState) = Scaffold { padding ->
    GetSourcesContent(
        state = state,
        firstRun = false,
        actions = remember { BrowseActions({}, {}, {}, {}, {}, {}) },
        onToggleLanguage = {},
        onAllLanguagesOff = {},
        onAddLanguage = {},
        onToggleStore = {},
        onToggleAdult = {},
        contentPadding = padding,
    )
}

@Composable
private fun ColumnScope.Languages(state: BrowseHomeState) {
    Text(
        text = stringResource(languageSheetTitle(state)),
        modifier = Modifier.padding(horizontal = 24.dp),
        style = MaterialTheme.typography.headlineSmall,
    )
    LanguageList(state, languageRows(state, state.enabledLanguages), onAdd = {}, onAll = {})
}

@Composable
internal fun History(message: String?, action: String? = null) {
    val snackbars = remember { SnackbarHostState() }
    if (message != null) {
        LaunchedEffect(Unit) { val _ = snackbars.showSnackbar(message, action, duration = SnackbarDuration.Indefinite) }
    }
    HistoryScreen(
        state = remember {
            val items = (0..11).map { at ->
                val series = Shelf.series(at)
                HistoryWithRelations(
                    id = at.toLong(),
                    chapterId = at.toLong(),
                    mangaId = series.id,
                    title = series.title,
                    chapterNumber = MangaOrdinal("${14 + at * 40}", "5").takeIf { at != 5 },
                    readAt = Shelf.now - (at * 7).hours,
                    readDuration = 60_000,
                    coverData = series.asMangaCover().copy(isMangaFavorite = at != 3),
                )
            }
            val days = items.groupBy { it.readAt!!.toLocalDateTime(TimeZoneContext.System.currentTimeZone()).date }
            HistoryViewModel.State(
                list = days.flatMap { (day, all) ->
                    listOf(HistoryUiModel.Header(day)) + all.map(HistoryUiModel::Item)
                },
            )
        },
        snackbarHostState = snackbars,
        onSearchQueryChange = {},
        onClickCover = {},
        onClickResume = { _, _ -> },
        onClickFavorite = {},
        onDialogChange = {},
    )
}

/** Every kind of message over a page: with and without something to do, short and too long. */
@Composable
private fun Toasts() = Surface(Modifier.fillMaxSize()) {
    Column(Modifier.padding(start = 20.dp, top = clockHeight(), end = 20.dp), Arrangement.spacedBy(20.dp)) {
        val long = "The page couldn't be loaded: the server says it is busy with something else and will be for a while"
        listOf(
            "46 read" to "Undo",
            "Added to library" to null,
            long to "WebView",
            long to null,
        ).forEach { (text, action) ->
            listOf(null, {}).forEach { close ->
                Toast(AnnotatedString(text), Modifier.widthIn(max = TOAST_WIDTH), action, {}, close)
            }
        }
    }
}

/** A page of a chapter. */
@Composable
internal fun Art() = Image(
    bitmap = remember { Drawn.picture("https://neiro.invalid/page/0").asImageBitmap() },
    contentDescription = null,
    modifier = Modifier.fillMaxSize(),
    contentScale = ContentScale.Fit,
)

@Composable
internal fun Reader() = Box(Modifier.fillMaxSize()) {
    Art()
    ReaderAppBars(
        visible = true,
        mangaTitle = Shelf.reading.title,
        chapterTitle = "Chapter 15: Which Has the Longest Name of All of Them",
        navigateUp = {},
        onClickTopAppBar = {},
        bookmarked = true,
        onToggleBookmarked = {},
        onOpenInWebView = {},
        onOpenInBrowser = {},
        onShare = {},
        chapterNavigatorType = ChapterNavigatorType.HORIZONTAL_RTL,
        verticalNavigatorHeight = 0.6f,
        onNextChapter = {},
        enabledNext = true,
        onPreviousChapter = {},
        enabledPrevious = false,
        currentPage = 12,
        totalPages = 148,
        onPageIndexChange = {},
        onPageIndexChangeFinished = {},
        showAutoScrollControls = false,
        onAutoScrollFaster = {},
        onStartAutoScroll = {},
        onAutoScrollSlower = {},
        readingMode = ReadingMode.RIGHT_TO_LEFT,
        onClickReadingMode = {},
        orientation = ReaderOrientation.FREE,
        onClickOrientation = {},
        cropEnabled = true,
        onClickCropBorder = {},
        onClickSettings = {},
    )
}
