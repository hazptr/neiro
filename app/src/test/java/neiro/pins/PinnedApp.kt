package neiro.pins

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import com.hippo.unifile.StoredFile
import com.hippo.unifile.UniFile
import eu.kanade.domain.base.BasePreferences
import eu.kanade.domain.chapter.interactor.SetReadStatus
import eu.kanade.domain.chapter.interactor.SyncChaptersWithSource
import eu.kanade.domain.chapter.model.toSChapter
import eu.kanade.domain.download.interactor.DeleteDownload
import eu.kanade.domain.manga.interactor.GetExcludedScanlators
import eu.kanade.domain.manga.interactor.UpdateManga
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.domain.track.interactor.RefreshTracks
import eu.kanade.domain.track.interactor.TrackChapter
import eu.kanade.domain.track.service.TrackPreferences
import eu.kanade.tachiyomi.data.cache.CoverCache
import eu.kanade.tachiyomi.data.download.DownloadCache
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.data.download.DownloadPendingDeleter
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.data.download.DownloadStore
import eu.kanade.tachiyomi.data.download.Downloader
import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.data.track.BaseTracker
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkConstructor
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationStrategy
import kotlinx.serialization.json.Json
import mihon.domain.migration.usecases.MigrateMangaUseCase
import mihon.domain.source.interactor.UpdateMangaFromRemote
import mihon.domain.source.models.RemoteMangaUpdate
import neiro.chapters.LockedFilterPreferences
import neiro.db.TestDatabase
import neiro.details.asGiven
import neiro.details.sourceTitle
import neiro.downloads.ChapterFiles
import neiro.downloads.CheckedMoveFs
import neiro.downloads.Crash
import neiro.downloads.DownloadIndex
import neiro.downloads.DownloadLocation
import neiro.downloads.DownloadQueue
import neiro.downloads.DownloadRows
import neiro.downloads.DownloadSizes
import neiro.downloads.DownloadedOnly
import neiro.downloads.FakeStorage
import neiro.downloads.FolderListing
import neiro.downloads.KeptChapters
import neiro.downloads.Listing
import neiro.downloads.NotOnSource
import neiro.downloads.NotOnSourceGraph
import neiro.downloads.SeriesFiles
import neiro.downloads.StoredFolders
import neiro.downloads.UnclearDownloads
import neiro.explorer.DownloadsExplorer
import neiro.explorer.ExplorerSelection
import neiro.home.SavedPages
import neiro.library.HiddenSeries
import neiro.migration.DownloadFiles
import neiro.migration.MigrateDownloadsPreferences
import neiro.migration.MigrationEnds
import neiro.migration.MoveDownloadsToTarget
import neiro.migration.MovePicked
import neiro.migration.NeiroMigrationGraph
import neiro.migration.TakesAlong
import neiro.migration.migrationGraph
import neiro.migrators.LibraryMerger
import neiro.migrators.MigratorStore
import neiro.migrators.Resolved
import neiro.migrators.planMigration
import neiro.pill.PillMessages
import neiro.place.PlaceReader
import neiro.preview.ChapterLanguagePreferences
import neiro.reader.ReadingList
import neiro.readinglog.ReadingLog
import neiro.series.FakeSharedPreferences
import neiro.series.SeriesSettings
import neiro.track.AutoTracking
import neiro.track.AutoTrackingWorker
import neiro.track.HiddenFromSites
import neiro.track.ListEntry
import neiro.track.TrackFinder
import neiro.track.Tracking
import neiro.trackers.MihonTracker
import neiro.undo.ReadMarks
import neiro.undo.tapMarkAsRead
import neiro.uploads.ChapterUploadsGraph
import neiro.uploads.ChapterUploadsPreferences
import neiro.uploads.SeriesListBindings
import neiro.uploads.SeriesListFilter
import neiro.uploads.SeriesLists
import org.junit.jupiter.api.extension.AfterAllCallback
import org.junit.jupiter.api.extension.BeforeAllCallback
import org.junit.jupiter.api.extension.ExtensionContext
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.core.metadata.comicinfo.ComicInfo
import tachiyomi.data.category.CategoryRepositoryImpl
import tachiyomi.data.chapter.ChapterRepositoryImpl
import tachiyomi.data.history.HistoryRepositoryImpl
import tachiyomi.data.manga.MangaRepositoryImpl
import tachiyomi.data.track.TrackRepositoryImpl
import tachiyomi.domain.category.interactor.GetCategories
import tachiyomi.domain.chapter.interactor.GetChapter
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.chapter.interactor.ShouldUpdateDbChapter
import tachiyomi.domain.chapter.interactor.UpdateChapter
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ReadingProgress
import tachiyomi.domain.download.service.DownloadPreferences
import tachiyomi.domain.history.interactor.GetNextChapters
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.manga.interactor.FetchInterval
import tachiyomi.domain.manga.interactor.GetLibraryManga
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaUpdate
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.domain.storage.service.StorageManager
import tachiyomi.domain.storage.service.StoragePreferences
import tachiyomi.domain.track.interactor.GetTracks
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.time.Duration.Companion.seconds

/**
 * The app's own classes around a series, wired as the app wires them, over the real database and a downloads folder in
 * memory: what the pins drive. Only sources, tracker sites, Android and the chapter refresh of a migration are made up.
 *
 * What is on the phone ([data], [storage], [preferences], the covers) outlives a [restart]; everything else is [now],
 * one run of the app.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class PinnedApp(
    private val scheme: String = "content",
    /** Whether the user gave every series a title of his own, which none of what is pinned may notice. */
    val isRetitled: Boolean = false,
) : AutoCloseable {

    val data = TestDatabase()
    val storage = FakeStorage()
    private val folder: File = Files.createTempDirectory("pins").toFile()
    private val shared = HashMap<String, FakeSharedPreferences>()
    private val preferences = preferences("app")

    /** The sources there are, by id. */
    val sites = LinkedHashMap<Long, HttpSource>()

    /** Android and the system: what the app is told by it is nothing here. */
    val context = mockk<Context>(relaxed = true) {
        every { applicationContext } returns this
        every { cacheDir } returns folder
        every { filesDir } returns folder
        every { noBackupFilesDir } returns folder
        every { getExternalFilesDir(any()) } answers { File(folder, firstArg()).apply { mkdirs() } }
        every { getSharedPreferences(any(), any()) } answers { preferences(firstArg()) }
    }

    /** Whether the app dies when it is to change the library, before anything of that is written. */
    var diesAtLibraryChange = false

    /** Whether this run's extensions, once asked for, ever finish loading. */
    private var sourcesLoad = true

    /** The storage has killed the app: what the code still does with the error isn't written. */
    private val isKilled get() = storage.ops > storage.crashAt

    /** Something holds the database for good, and would hold up its close too. */
    private var isStuck = false

    var now: Run
        private set

    private fun preferences(name: String) = shared.getOrPut(name) { FakeSharedPreferences(tellsAtOnce = true) }

    @IgnorableReturnValue
    fun source(id: Long, called: String): HttpSource = mockk<HttpSource>(relaxed = true) {
        every { this@mockk.id } returns id
        every { name } returns called
        every { language } returns "en"
        every { this@mockk.toString() } returns "$called (EN)"
    }.also { sites[id] = it }

    /** One run of the app, from its start until it is killed. */
    inner class Run {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val store = AndroidPreferenceStore(preferences)
        val messages = PillMessages()

        val readingLog = ReadingLog(data.db)
        val chapters = ChapterRepositoryImpl(data.database)
        val mangas: MangaRepository = object : MangaRepository by MangaRepositoryImpl(
            data.database,
            data.edits,
        ) {
            override suspend fun updateAll(mangaUpdates: List<MangaUpdate>): Boolean {
                if (diesAtLibraryChange || isKilled) throw Crash()
                return MangaRepositoryImpl(data.database, data.edits).updateAll(mangaUpdates)
            }
        }
        val tracks = TrackRepositoryImpl(data.database)
        val history = HistoryRepositoryImpl(data.database, readingLog, data.edits)
        private val categories = GetCategories(CategoryRepositoryImpl(data.database))
        private val getManga = GetManga(mangas)
        private val getChapter = GetChapter(chapters)
        private val getChapters = GetChaptersByMangaId(chapters)
        private val getTracks = GetTracks(tracks)
        private val updateManga =
            UpdateManga(mangas, FetchInterval(getChapters))

        val kept = KeptChapters(data.db, scope)
        val settings = SeriesSettings(data.db, preferences, scope, isRestoring = { false })
        val lockedFilter = LockedFilterPreferences(preferences, settings)
        val uploads = ChapterUploadsPreferences(store, settings)
        val languages = ChapterLanguagePreferences(preferences, settings)
        val library = LibraryPreferences(store)
        val downloading = DownloadPreferences(store)
        val tracking = TrackPreferences(store)

        val covers = CoverCache(scope, context)

        /** The extensions, which the app loads by the stores in its database. */
        private val loaded = scope.async(start = CoroutineStart.LAZY) {
            if (!sourcesLoad) awaitCancellation()
            data.db.query("SELECT 1 FROM extension_store") { }
            sites
        }
        val sourceManager = mockk<SourceManager> {
            coEvery { get(any<Long>()) } coAnswers { loaded.await()[firstArg<Long>()] }
            coEvery { getOrStub(any()) } coAnswers { loaded.await().getValue(firstArg()) }
            coEvery { getOnlineSources() } coAnswers { loaded.await().values.toList() }
            coEvery { getStubSources() } returns emptyList()
        }
        val storageManager = mockk<StorageManager> {
            every { getDownloadsDirectory() } returns StoredFile(storage, "", scheme)
            every { getLocalSourceDirectory() } returns null
            every { changes } returns MutableSharedFlow()
        }

        /** No folder was picked. */
        val location =
            DownloadLocation(context, StoragePreferences(mockk { every { path() } returns "" }, store), storageManager)

        val provider = DownloadProvider(context, storageManager, library, DownloadIndex(data.db))
        val index = DownloadCache(scope, context, provider, sourceManager, storageManager)
        val chapterFiles = ChapterFiles(provider, index, sourceManager, chapters, kept, data.db, store)

        /** What stopped a download. */
        @Volatile
        private var failure: Throwable? = null

        /** Lets every chapter be downloaded, once. */
        private val queueRules = mockk<DownloadQueue>(relaxed = true) {
            every { mayRun(any()) } returns true
            every { isPending(any()) } answers { firstArg<Download>().status != Download.State.ERROR }
            every { toRun(any()) } answers { firstArg() }
            coEvery { trying(any(), any()) } coAnswers { secondArg<suspend () -> Unit>()() }
            coEvery { failed(any(), any<Throwable>()) } answers { failure = secondArg() }
        }
        private val downloader = Downloader(
            scope = scope,
            context = context,
            provider = provider,
            cache = index,
            sourceManager = sourceManager,
            chapterCache = mockk(relaxed = true),
            downloadPreferences = downloading,
            xml = mockk {
                every { encodeToString(any<SerializationStrategy<ComicInfo>>(), any<ComicInfo>()) } returns ""
            },
            getCategories = categories,
            getTracks = getTracks,
            chapterAudio = mockk(relaxed = true),
            store = DownloadStore(context, sourceManager, Json, getManga, getChapter),
            notifier = mockk(relaxed = true),
            neiroQueue = queueRules,
            chapterFiles = chapterFiles,
        )
        val fs = CheckedMoveFs(storage)
        val folders = StoredFolders(context, provider, index, downloader, sourceManager, location, fs)
        val seriesFiles = SeriesFiles(provider, index, downloader, chapterFiles, folders, sourceManager)
        val downloads = DownloadManager(
            context = context,
            provider = provider,
            cache = index,
            getCategories = categories,
            getManga = getManga,
            getChapter = getChapter,
            sourceManager = sourceManager,
            downloadPreferences = downloading,
            downloader = downloader,
            pendingDeleter = DownloadPendingDeleter(context, Json),
            neiroQueue = mockk(relaxed = true),
            seriesFiles = seriesFiles,
            neiroLocation = location,
            folderRequest = mockk { every { holdsBack() } returns false },
        )

        // The real one asks Android for more than there is
        val base = mockk<BasePreferences> {
            every { downloadedOnly } returns store.getBoolean("downloaded_only", false)
        }
        val lists = SeriesListFilter(uploads, languages, lockedFilter, kept, seriesFiles, mangas)
        val shown = SeriesListBindings.providesShownUploads(lists, mangas, chapters, data.db)
        val counts = SeriesListBindings.providesChapterListCounts(lists, shown, mangas)
        private val onlyDownloaded = DownloadedOnly(base, index)
        val readerPreferences = ReaderPreferences(store)
        val reading = ReadingList(readerPreferences, lists, onlyDownloaded, chapters)
        val places = PlaceReader(
            data.db,
            onlyDownloaded,
            SavedPages(data.db, context),
            getManga,
            getChapters,
            GetExcludedScanlators(mangas),
            lists,
        )
        val nextChapters = GetNextChapters(getChapters, getManga, history)
        val libraryManga = GetLibraryManga(mangas)

        // Tracking

        private val both = listOf(tracker(1), tracker(2))
        private val trackerManager = mockk<TrackerManager> {
            every { trackers } returns both
            every { get(any<Long>()) } answers { both.find { it.id == firstArg<Long>() } }
        }

        private fun tracker(id: Long) = mockk<BaseTracker>(relaxed = true) {
            every { this@mockk.id } returns id
            every { isLoggedIn } returns true
            every { isLoggedInFlow } returns MutableStateFlow(true)
            every { supportsPrivateTracking } returns (id == 2L)
        }

        private val hidden = HiddenFromSites(mockk { coEvery { await(any()) } returns false }, mockk())
        val parts = Tracking(
            data.db,
            data.edits,
            settings,
            store,
            both.map { MihonTracker(it, tracking) },
            scope,
            tracks,
            mockk(relaxed = true),
            hidden::isHidden,
        )
        val said = parts.answers
        val finder = TrackFinder(
            tracks,
            trackerManager,
            parts.logins,
            parts.wishes,
            parts.identity,
            hidden,
            said,
            GetLibraryManga(mangas),
        )
        val auto = AutoTracking(
            context = context,
            appScope = scope,
            getManga = getManga,
            getChapters = getChapters,
            trackPreferences = tracking,
            identity = parts.identity,
            finder = finder,
            logins = parts.logins,
            said = said,
            wishes = parts.wishes,
            proofs = parts.proofs,
            listEntry = ListEntry(tracks, getChapters, mockk { coEvery { await(any()) } returns emptyList() }),
            store = parts.scans,
            choices = parts.choices,
            db = data.db,
            preferenceStore = store,
        )

        // Downloads

        private val takesAlong =
            TakesAlong(
                context,
                messages,
                getManga,
                updateManga,
                covers,
                readingLog,
                lockedFilter,
                auto,
                parts.wishes,
                parts.proofs,
                getTracks,
                data.edits,
                data.db,
            )
        private val ends = MigrationEnds(context, messages, takesAlong, getManga, data.db)
        val files = DownloadFiles(
            provider = provider,
            downloadCache = index,
            downloadManager = downloads,
            folders = folders,
            fs = fs,
            chapterFiles = chapterFiles,
            storageManager = storageManager,
            location = location,
            sourceManager = sourceManager,
            mangaRepository = mangas,
            chapterRepository = chapters,
            db = data.db,
            preferenceStore = store,
            ends = ends,
            locals = mockk(),
            scope = scope,
        )
        private val moveDownloads = MoveDownloadsToTarget(
            context = context,
            preferences = MigrateDownloadsPreferences(store),
            uploadsPreferences = uploads,
            provider = provider,
            downloadManager = downloads,
            getChaptersByMangaId = getChapters,
            getManga = getManga,
            messages = messages,
            files = files,
            folders = folders,
            ends = ends,
            chapterRepository = chapters,
            sourceManager = sourceManager,
            sourcePreferences = SourcePreferences(store),
        )

        /** The chapters the trackers were told of, as series to number. */
        val told = ArrayList<Pair<Long, Double>>()

        /** What marks bring runs here, so a test can wait for it. */
        private val marking = CoroutineScope(SupervisorJob(scope.coroutineContext.job) + Dispatchers.IO)
        private val delete = DeleteDownload(sourceManager, downloads)
        val marks = ReadMarks(
            context = context,
            appScope = marking,
            setReadStatus = SetReadStatus(downloading, delete, mangas, chapters),
            chapterRepository = chapters,
            mangaRepository = mangas,
            downloadPreferences = downloading,
            deleteDownload = delete,
            refreshTracks = mockk<RefreshTracks> { coEvery { await(any()) } returns emptyList() },
            getTracks = getTracks,
            trackChapter = mockk<TrackChapter> {
                coEvery { await(any(), any(), any(), any(), any()) } answers {
                    synchronized(told) { told += secondArg<Long>() to thirdArg<ReadingProgress>().number!! }
                }
            },
            trackers = mockk<TrackerManager> {
                every { get(any<Long>()) } returns mockk<BaseTracker> {
                    every { supportsVolumes } returns false
                    every { supportsFractionalChapters } returns true
                }
            },
            trackPreferences = tracking,
            autoTracking = auto,
            shown = shown,
            preferenceStore = store,
        )

        /** Marks the chapters [ids] in the app, with a way back that is [undone] or goes; returns once all is done. */
        suspend fun mark(vararg ids: Long, read: Boolean = true, track: Boolean = true, undone: suspend () -> Boolean) {
            val _ = marks.mark(read, track, { ids.map { chapter(it) } }) { undone() }
            marking.coroutineContext.job.children.forEach { it.join() }
        }

        /** Taps Mark as read on the notification of the chapters [ids], of one series; returns once all is done. */
        suspend fun tapMarkAsRead(vararg ids: Long) {
            val read = ids.map { chapter(it) }
            tapMarkAsRead(
                read.first().mangaId,
                read.map { it.url },
                listOf(
                    marking,
                    marks,
                    downloading,
                    getManga,
                    getChapter,
                    UpdateChapter(chapters),
                    sourceManager,
                    downloads,
                ),
            )
            marking.coroutineContext.job.children.forEach { it.join() }
        }

        // The ways a series goes to another source

        private val migrate = MigrateMangaUseCase(
            scope = scope,
            sourcePreferences = SourcePreferences(store),
            trackerManager = trackerManager,
            sourceManager = sourceManager,
            downloadManager = downloads,
            getChaptersByMangaId = getChapters,
            chapterRepository = chapters,
            getCategories = categories,
            mangaRepository = mangas,
            getTracks = getTracks,
            trackRepository = tracks,
            updateMangaFromRemote = mockk<UpdateMangaFromRemote> {
                coEvery { this@mockk.invoke(any<Manga>(), any(), any(), any(), any()) } answers {
                    Result.success(RemoteMangaUpdate(firstArg(), emptyList()))
                }
            },
            moveDownloadsToTarget = moveDownloads,
        )
        val migrators = MigratorStore(data.db, readingLog, provider.neiroIndex)
        private val merger = LibraryMerger(
            store = migrators,
            mangaRepository = mangas,
            getChaptersByMangaId = getChapters,
            chapterRepository = chapters,
            getCategories = categories,
            getTracks = getTracks,
            trackRepository = tracks,
            trackerManager = trackerManager,
            sourceManager = sourceManager,
            coverCache = covers,
            downloadManager = downloads,
            libraryPreferences = library,
            downloadFiles = files,
            folders = folders,
            messages = messages,
            takesAlong = takesAlong,
            autoTracking = auto,
            db = data.db,
            context = context,
        )
        val sync = SyncChaptersWithSource(
            downloadManager = downloads,
            downloadProvider = provider,
            chapterRepository = chapters,
            shouldUpdateDbChapter = ShouldUpdateDbChapter(),
            updateManga = updateManga,
            getExcludedScanlators = mockk { coEvery { await(any()) } returns emptySet() },
            libraryPreferences = library,
        )
        private val sizes = DownloadSizes(context, folders, location, fs)
        val explorer = DownloadsExplorer(
            context = context,
            sourceManager = sourceManager,
            mangaRepository = mangas,
            rows = DownloadRows(
                provider,
                index,
                sourceManager,
                getManga,
                chapters,
                data.db,
                chapterFiles,
                kept,
                sizes,
                files,
            ),
            sizes = sizes,
            unclear = UnclearDownloads(provider, index, chapterFiles, mangas, chapters, data.db, files, folders),
            seriesFiles = seriesFiles,
            movePicked = MovePicked(files, folders, sizes, chapterFiles, moveDownloads, chapters, sourceManager),
            moveToLocal = mockk(),
            messages = messages,
            scope = scope,
        )

        suspend fun migrate(from: Long, to: Long, isCopy: Boolean = false) {
            // What it did is said when its coroutine ends
            coroutineScope { migrate(manga(from), manga(to), replace = !isCopy) }
            settings.flush()
        }

        /** A source migrator of the source [to] has [ids] at [url] there, called [title] unless null. */
        suspend fun sourceMigrates(ids: List<Long>, to: Long, url: String, title: String? = null) {
            val resolved = ids.map { id -> manga(id).let { Resolved(id, it.source, it.url, url) } }
            val held = mangas.getMangaByUrlAndSourceId(url, to)?.id
            val details = title?.let { called ->
                val given = SManga.create().also { it.url = url }.also { it.title = called }
                ids.associateWith { given }
            }
            merger.apply(planMigration(to, resolved) { held }, sites.getValue(to), details.orEmpty())
            settings.flush()
        }

        /** Gives the series [id] the cover [text]. */
        suspend fun cover(id: Long, text: String) = covers.setCustomCoverToCache(manga(id), text.byteInputStream())

        suspend fun manga(id: Long): Manga = mangas.getMangaById(id)

        suspend fun chaptersOf(mangaId: Long): List<Chapter> = chapters.getChapterByMangaId(mangaId)

        suspend fun chapter(id: Long): Chapter = getChapter.await(id)!!

        /** Puts the chapters [ids] in the download queue. */
        suspend fun queue(vararg ids: Long) = downloader.updateQueue { queue ->
            queue + ids.map { id ->
                runBlocking {
                    val chapter = chapter(id)
                    val manga = manga(chapter.mangaId)
                    Download(sites.getValue(manga.source), manga, chapter)
                }
            }
        }

        suspend fun startDownloads() {
            downloader.start() shouldBe true
        }

        /** Downloads the chapters [ids], of one series, one [page] each, as folders. */
        suspend fun download(vararg ids: Long, page: ByteArray = byteArrayOf(1)) {
            downloading.saveChaptersAsCBZ.set(false)
            failure = null
            val manga = manga(chapter(ids.first()).mangaId)
            val source = sites.getValue(manga.source)
            val folder = "/${provider.getSourceDirName(source)}/${provider.getMangaDirName(manga.sourceTitle)}"
            val filled = HashSet<String>()
            coEvery { source.getPageList(any()) } answers {
                // They are there already. Only in this chapter's folder: the one before it may be done at any moment
                storage.names(folder).filter { it.endsWith(Downloader.TMP_DIR_SUFFIX) && filled.add(it) }
                    .forEach { dir ->
                        listOf("001.jpg", ".nomedia").forEach { storage.putFile("$folder/$dir", it, page) }
                    }
                listOf(Page("", "/1"))
            }
            // The run of the download before may still go on, and takes these too
            if (downloader.queueChapters(manga, ids.map { chapter(it) }, autoStart = true)) downloader.start()
            while (queued.any { it in ids }) {
                failure?.let { throw it }
                delay(1)
                // Nor did it take these if that one was just ending
                if (!downloader.isRunning) downloader.start()
            }
        }

        /** Makes the archive [name] of what was downloaded so far, the last step of a download. */
        fun archive(name: String) {
            val dir = StoredFile(storage, OLD_FOLDER, scheme)
            val _ = Downloader::class.java.declaredMethods.single { it.name == "archiveChapter" }
                .apply { isAccessible = true }
                .invoke(downloader, dir, name, dir.findFile("${name}_tmp"))
        }

        val queued get() = downloads.queueState.value.map { it.chapter.id }

        /** The chapters of [mangaId] the lists show as downloaded. */
        suspend fun downloaded(mangaId: Long): Set<Long> {
            index.awaitIndex()
            // As after the look that comes with a rebuild
            val _ = chapterFiles.of(manga(mangaId))
            return downloads.getDownloadedChapterIds(chaptersOf(mangaId), manga(mangaId))
        }

        suspend fun deleteFromSeries(mangaId: Long, vararg ids: Long) {
            index.awaitIndex()
            val manga = manga(mangaId)
            downloads.deleteChapters(ids.map { chapter(it) }, manga, sites.getValue(manga.source))
        }

        suspend fun deleteAllFromSeries(mangaId: Long) {
            index.awaitIndex()
            val manga = manga(mangaId)
            downloads.deleteManga(manga, sites.getValue(manga.source))
        }

        /** Deletes in Manage downloads: the files [names] of the one series there, or of [OLD]; without any the series. */
        suspend fun deleteInManage(vararg names: String) {
            // The names with their extension
            explorer.scan() shouldBe true
            val all = explorer.load(emptySet())
            val series = all.singleOrNull() ?: all.single { it.manga?.id == OLD }
            val chapters = series.chapters.filter { it.file in names }
            check(chapters.size == names.size) { "Only ${series.chapters.map { it.file }}" }
            explorer.delete(listOf(ExplorerSelection(series, chapters.takeIf { names.isNotEmpty() })))
        }

        /** The source lists [chapters] for the series [mangaId] now. */
        suspend fun refresh(mangaId: Long, chapters: List<Chapter>) {
            index.awaitIndex()
            val manga = manga(mangaId)
            val _ = sync.await(chapters.map { it.toSChapter() }, manga.asGiven(), sites.getValue(manga.source))
        }

        fun messages(): Int = generateSequence { messages.messages.tryReceive().getOrNull() }.count()
    }

    init {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        HiddenSeries.publish(emptySet(), emptySet())
        Phone.app = this
        now = Run()
        NotOnSource.graph = { graph }
        NotOnSource.ifIdle = { manga, block -> now.files.ifIdle(manga, block) }
        NotOnSource.afterRebuild = {}
    }

    private val graph = object : NotOnSourceGraph {
        override val keptChapters get() = now.kept
        override val chapterRepository get() = now.chapters
        override val mangaRepository get() = now.mangas
        override val downloadManager get() = now.downloads
        override val seriesFiles get() = now.seriesFiles
        override val downloadProvider get() = now.provider
        override val getManga get() = GetManga(now.mangas)
        override val downloadLocation get() = now.location
        override val downloadCache get() = now.index
        override val libraryPreferences get() = now.library
        override val sourceManager get() = now.sourceManager
        override val historyRepository get() = now.history
        override val chapterFiles get() = now.chapterFiles
        override val folderListing = mockk<FolderListing> {
            every { isEmpty(any()) } answers {
                (storage.list(firstArg<UniFile>().uri.toString()) as? Listing.Listed)?.nodes?.isEmpty() == true
            }
        }
    }

    /** The app is killed, and started again with what is on the phone; what a move left is put right. */
    suspend fun restart(sourcesLoad: Boolean = true, clearsCache: Boolean = false) {
        now.scope.coroutineContext.job.cancelAndJoin()
        if (clearsCache) folder.listFiles().orEmpty().filter { it.name.startsWith("dl_index") }.forEach { it.delete() }
        storage.crashAt = Int.MAX_VALUE
        storage.diesAfter = false
        diesAtLibraryChange = false
        this.sourcesLoad = sourcesLoad
        now = Run()
        // Nothing has read the series settings or the sources yet. A sweep that waits for the database it holds never ends
        isStuck = withTimeoutOrNull(10.seconds) { now.files.awaitSweep() } == null
        check(!isStuck) { "The sweep doesn't end" }
        now.settings.flush()
    }

    override fun close() {
        // What still runs uses the database, and what the next app has in the objects there is one of
        if (isStuck) now.scope.cancel() else runBlocking { now.scope.coroutineContext.job.cancelAndJoin() }
        if (!isStuck) data.close()
        HiddenSeries.reset()
        Dispatchers.resetMain()
        folder.deleteRecursively()
    }

    /**
     * What of Android and of the app's own objects is found without being handed over, for the classes whose tests are
     * [pinned]: it leads to the one [app] there is. Once per class, as making and undoing it takes most of a second.
     */
    class Phone :
        BeforeAllCallback,
        AfterAllCallback {

        override fun beforeAll(context: ExtensionContext) {
            mockkStatic(Uri::class, UniFile::class)
            every { Uri.parse(any()) } answers { StoredFile.uriOf(firstArg(), app.scheme) }
            every { UniFile.fromUri(any(), any()) } answers {
                StoredFile(app.storage, secondArg<Uri>().toString(), app.scheme)
            }
            // The index on disk: none there, and none gets there
            mockkConstructor(AtomicFile::class)
            every { anyConstructed<AtomicFile>().baseFile } answers { File(app.folder, "none") }
            every { anyConstructed<AtomicFile>().startWrite() } throws IOException()
            every { anyConstructed<AtomicFile>().delete() } returns Unit
            mockkStatic(MIGRATION_GRAPH)
            every { migrationGraph() } answers {
                mockk<NeiroMigrationGraph> { every { downloadFiles } answers { app.now.files } }
            }
            mockkObject(*objects)
            every { AutoTrackingWorker.start(any()) } returns Unit
            every { AutoTrackingWorker.isRunning(any()) } returns MutableStateFlow(false)
            every { AutoTracking.instance } answers { app.now.auto }
            every { SeriesLists.graph } answers {
                mockk<ChapterUploadsGraph> {
                    every { mangaRepository } answers { app.now.mangas }
                    every { chapterRepository } answers { app.now.chapters }
                    every { chapterUploadsPreferences } answers { app.now.uploads }
                    every { seriesListFilter } answers { app.now.lists }
                    every { shownUploads } answers { app.now.shown }
                    every { chapterListCounts } answers { app.now.counts }
                }
            }
        }

        override fun afterAll(context: ExtensionContext) {
            unmockkObject(*objects)
            unmockkConstructor(AtomicFile::class)
            unmockkStatic(MIGRATION_GRAPH)
            unmockkStatic(Uri::class, UniFile::class)
        }

        private val objects = arrayOf(
            AutoTracking.Companion,
            AutoTrackingWorker.Companion,
            SeriesLists,
        )

        companion object {
            lateinit var app: PinnedApp
            private const val MIGRATION_GRAPH = "neiro.migration.MigrateDownloadsOptionKt"
        }
    }
}
