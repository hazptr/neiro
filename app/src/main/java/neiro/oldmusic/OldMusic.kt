package neiro.oldmusic

import android.content.Context
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import dev.icerock.moko.resources.StringResource
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.util.system.workManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import logcat.LogPriority
import neiro.bgm.ChapterAudioSupport
import neiro.downloads.DownloadLocation
import neiro.downloads.FolderRequest
import neiro.downloads.MoveFs
import neiro.downloads.StoredFolders
import neiro.explorer.DownloadsExplorer
import neiro.library.HiddenSeries
import neiro.migration.DownloadFiles
import neiro.pill.PillMessage
import neiro.pill.PillMessages
import nl.adaptivity.xmlutil.serialization.XML
import tachiyomi.core.common.i18n.pluralStringResource
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.domain.storage.service.StorageManager
import tachiyomi.i18n.MR
import tachiyomi.source.local.LocalSource
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

@ContributesTo(AppScope::class)
interface OldMusicGraph {
    val oldMusic: OldMusic
}

/**
 * The one-time conversion of music downloaded by Neiro up to 0.21.3.45 to today's format ([MusicConverter]): looks for
 * it once per storage location, asks, and says how it goes. To be deleted with this package some time in 2027.
 */
@Inject
@SingleIn(AppScope::class)
class OldMusic internal constructor(
    private val context: Context,
    private val downloads: DownloadFiles,
    private val folders: StoredFolders,
    fs: MoveFs,
    private val storageManager: StorageManager,
    private val location: DownloadLocation,
    private val folderRequest: FolderRequest,
    private val explorer: DownloadsExplorer,
    private val messages: PillMessages,
    private val readerPreferences: ReaderPreferences,
    private val mangaRepository: MangaRepository,
    chapterAudio: ChapterAudioSupport,
    xml: XML,
    json: Json,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val work = OldMusicWork(
        file = File(context.filesDir, "neiro_old_music.json"),
        fs = fs,
        converter = MusicConverter(
            fs,
            SafMusicFiles(context),
            xml,
            json,
            chapterAudio::isAudioFile,
            locked = { folder, block ->
                downloads.withFolders(listOf(folder)) {
                    val isMoving = downloads.moves.openJournals().any { it.origin == folder || it.target == folder }
                    if (isMoving) {
                        val _ = folders.place(folder)?.let { downloads.recover(it) }
                    }
                    block()
                }
            },
        ),
        storage = {
            location.root()?.let {
                Storage(it.uri.toString(), storageManager.getLocalSourceDirectory()?.uri?.toString())
            }
        },
    )

    /** Null while there is nothing to say. */
    val line: Flow<OldMusicLine?> = combine(
        flow { emitAll(work.state) },
        work.share,
        HiddenSeries.hidden,
        readerPreferences.bgmEnabled.changes(),
    ) { state, share, hidden, isOn -> state.line(share, hidden, isOn) }
        .distinctUntilChanged()
        .flowOn(Dispatchers.IO)

    /** What failed and can be shown now. */
    internal val failed: Flow<List<FailedChapter>> =
        combine(flow { emitAll(work.state) }, HiddenSeries.hidden) { state, hidden ->
            state.open.filter { it.mangaId !in hidden }
        }.flowOn(Dispatchers.IO)

    internal val sheet = MutableStateFlow(false)

    private val watching = AtomicBoolean(false)

    /** Looks for old music now and in each storage location picked later, and goes on with a conversion cut short. */
    fun watch() {
        if (!watching.compareAndSet(false, true)) return
        scope.launch {
            combine(
                storageManager.changes.onStart { emit(Unit) },
                location.picks,
                readerPreferences.bgmEnabled.changes(),
            ) { _, _, isOn -> isOn }.conflate().collect { isOn ->
                if (!isOn && work.state.value.phase != Phase.RUNNING) return@collect
                downloads.awaitSweep()
                if (work.check()) convert()
            }
        }
    }

    /** Converts what is left. */
    fun convert() {
        scope.launch {
            OldMusicWorker.seen(context)
            work.change {
                val isNew = it.phase == Phase.ASK || it.phase == Phase.LATER
                it.copy(phase = Phase.RUNNING, done = if (isNew) 0 else it.done)
            }
            OldMusicWorker.start(context.workManager)
        }
    }

    /** Tries all that failed again. */
    fun retry() {
        scope.launch {
            OldMusicWorker.seen(context)
            work.change { state ->
                state.copy(
                    phase = Phase.RUNNING,
                    left = state.left + state.open.map { it.chapter },
                    failed = state.failed - state.open.toSet(),
                )
            }
            OldMusicWorker.start(context.workManager)
        }
    }

    fun notNow() {
        scope.launch { work.change { it.copy(phase = Phase.LATER) } }
    }

    fun stop() {
        scope.launch {
            work.change { if (it.phase == Phase.RUNNING) it.copy(phase = Phase.STOPPED) else it }
            OldMusicWorker.stop(context.workManager)
            work.idle()
            val state = work.state.value
            if (state.phase == Phase.STOPPED) {
                val text = context.stringResource(MR.strings.neiro_updates_stopped, state.at, state.total)
                say(text, MR.strings.neiro_updates_continue, ::convert)
            }
        }
    }

    /** What failed was shown. */
    internal fun seen() {
        sheet.value = false
        scope.launch {
            work.change { state ->
                state.copy(failed = state.failed.map { it.copy(seen = it.seen || it.reason == Reason.DAMAGED) })
            }
        }
    }

    fun choose() = folderRequest.choose()

    /** For [OldMusicWorker]. */
    internal suspend fun run() {
        downloads.awaitSweep()
        val end = try {
            work.run()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Converting old music stopped" }
            work.change { it.copy(phase = Phase.STOPPED) }
            return
        }
        when (end) {
            End.DONE -> ended()
            End.LOST -> lost()
            End.OFF -> Unit
        }
    }

    private suspend fun ended() {
        val named = named(work.state.value.open)
        val hidden = HiddenSeries.awaitHidden()
        val failed = named.count { hidden != null && it.mangaId !in hidden }
        val done = work.state.value.done
        work.change { state ->
            state.copy(
                phase = Phase.ASK,
                done = if (named.isEmpty()) 0 else done,
                failed = state.failed.filter { it.seen } + named,
            )
        }
        val converted = context.pluralStringResource(MR.plurals.neiro_old_music_done, done, done)
        if (failed == 0) return say(converted)
        val some = context.stringResource(MR.strings.neiro_updates_failed_count, failed)
        say("$converted · $some", MR.strings.neiro_setup_show) { sheet.value = true }
        if (!isInFront()) {
            val text = context.stringResource(MR.strings.neiro_old_music_left, failed)
            OldMusicWorker.notifyEnd(context, text, showsSheet = true)
        }
    }

    private fun lost() {
        val isChosen = location.granted()
        work.change { it.copy(phase = if (isChosen) Phase.LOST else Phase.NO_FOLDER) }
        val text = context.stringResource(MR.strings.neiro_old_music_lost)
        if (isChosen) {
            say(
                text,
                MR.strings.action_retry,
                ::convert,
            )
        } else {
            say(text, MR.strings.neiro_setup_choose, ::choose)
        }
        if (!isInFront()) OldMusicWorker.notifyEnd(context, text, showsSheet = false)
    }

    /** [failed] by the names the app has for them. */
    private suspend fun named(failed: List<FailedChapter>): List<FailedChapter> {
        if (failed.isEmpty()) return failed
        val series = explorer.load(emptySet()).associateBy { it.ref }
        return failed.map { item ->
            val (folder, file) = item.chapter
            if (folder.isLocal) {
                val manga = mangaRepository.getMangaByUrlAndSourceId(folder.series, LocalSource.ID)
                return@map item.copy(series = manga?.title ?: item.series, mangaId = manga?.id)
            }
            val known = series[folder] ?: return@map item
            item.copy(
                series = known.title,
                title = known.chapters.find { it.file == file }?.title ?: item.title,
                mangaId = known.manga?.id,
            )
        }
    }

    private fun say(text: String, label: StringResource? = null, action: () -> Unit = {}) {
        val button = label?.let { PillMessage.Action(context.stringResource(it)) { action() } }
        messages.messages.trySend(PillMessage(text, button))
    }

    private fun isInFront() = ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
}
