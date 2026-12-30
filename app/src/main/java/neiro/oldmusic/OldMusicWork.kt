package neiro.oldmusic

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import logcat.LogPriority
import neiro.downloads.FolderRef
import neiro.downloads.Listing
import neiro.downloads.MoveFs
import tachiyomi.core.common.util.system.logcat
import java.io.File

/** The folders downloads are in, by uri. */
internal data class Storage(val downloads: String, val local: String?) {
    val key get() = "$downloads\n$local"
}

@Serializable
internal enum class Phase { ASK, LATER, RUNNING, STOPPED, LOST, NO_FOLDER }

/** A chapter that couldn't be converted; [title] and [series] as the app names them, once known. */
@Serializable
internal data class FailedChapter(
    val chapter: OldChapter,
    val reason: Reason,
    val needed: Long = 0,
    val series: String = chapter.folder.series,
    val title: String = chapter.name.removeSuffix(".cbz"),
    val mangaId: Long? = null,
    /** A damaged one the user was shown: trying again can't help it. */
    val seen: Boolean = false,
)

@Serializable
internal data class OldMusicState(
    val phase: Phase = Phase.ASK,
    /** The [Storage.key] the rest is about. */
    val storage: String? = null,
    val scanned: Boolean = false,
    /** The last series folder a scan under way looked into. */
    val scannedTo: String? = null,
    val left: List<OldChapter> = emptyList(),
    val done: Int = 0,
    val failed: List<FailedChapter> = emptyList(),
    /** Some weren't where they were: they may be elsewhere. */
    val scanAgain: Boolean = false,
) {
    val open: List<FailedChapter> get() = failed.filterNot { it.seen }
    val at: Int get() = done + open.size
    val total: Int get() = at + left.size
}

/** What there is to say of old music. */
sealed interface OldMusicLine {
    data class Ask(val chapters: Int, val later: Boolean) : OldMusicLine
    data class Running(val at: Int, val total: Int, val share: Float) : OldMusicLine
    data class Stopped(val at: Int, val total: Int) : OldMusicLine
    data class Failed(val chapters: Int) : OldMusicLine
    data object Lost : OldMusicLine
    data object NoFolder : OldMusicLine

    /** Said over the tabs, not in More. */
    val isNow: Boolean get() = this is Running || (this is Ask && !later)
}

/** [share]: of the chapter being converted. [isOn]: whether background music is. */
internal fun OldMusicState.line(share: Float, hidden: Set<Long>, isOn: Boolean): OldMusicLine? {
    val failed = open.count { it.mangaId !in hidden }
    return when {
        phase == Phase.RUNNING ->
            OldMusicLine.Running((at + 1).coerceAtMost(total), total, (at + share) / total.coerceAtLeast(1))

        !isOn || !scanned -> null

        phase == Phase.STOPPED -> OldMusicLine.Stopped(at, total)

        phase == Phase.LOST -> OldMusicLine.Lost

        phase == Phase.NO_FOLDER -> OldMusicLine.NoFolder

        left.isNotEmpty() -> OldMusicLine.Ask(left.size, later = phase == Phase.LATER)

        failed > 0 -> OldMusicLine.Failed(failed)

        else -> null
    }
}

internal enum class End {
    DONE,

    /** The storage is gone. */
    LOST,

    /** There is nothing to run any more. */
    OFF,
}

/** Finds the old chapters and converts them, one at a time, remembering in [file] how far it is. */
internal class OldMusicWork(
    private val file: File,
    private val fs: MoveFs,
    private val converter: MusicConverter,
    /** Null while there is none. */
    private val storage: () -> Storage?,
) {
    private val working = Mutex()

    private val _state: MutableStateFlow<OldMusicState> by lazy { MutableStateFlow(read()) }
    val state: StateFlow<OldMusicState> get() = _state.asStateFlow()

    private val _share = MutableStateFlow(0f)
    val share: StateFlow<Float> = _share.asStateFlow()

    private var savedAt = 0L

    /** [soon]: written within a few seconds, as what is lost with it is found out again. */
    fun change(soon: Boolean = false, change: (OldMusicState) -> OldMusicState) {
        _state.update(change)
        if (!soon || System.nanoTime() - savedAt > SAVE_EVERY_NANOS) save()
    }

    /** Waits until nothing is being converted or looked for. */
    suspend fun idle() = working.withLock {}

    /** Looks for old chapters where that wasn't done yet; whether a conversion is to go on. */
    suspend fun check(): Boolean = working.withLock {
        val storage = reachable() ?: return false
        val now = _state.value
        when {
            now.storage != storage.key || !now.scanned -> scan(storage)
            now.phase == Phase.RUNNING || now.phase == Phase.LOST || now.phase == Phase.NO_FOLDER -> return true
        }
        false
    }

    suspend fun run(): End = working.withLock {
        try {
            convertAll()
        } finally {
            _share.value = 0f
            save()
        }
    }

    private suspend fun convertAll(): End {
        if (_state.value.phase != Phase.RUNNING) return End.OFF
        val storage = reachable() ?: return End.LOST
        while (_state.value.storage == storage.key) {
            currentCoroutineContext().ensureActive()
            val chapter = _state.value.left.firstOrNull()
            if (chapter == null) {
                if (!_state.value.scanAgain) return End.DONE
                val found = ArrayList<OldChapter>()
                if (!eachFolder(storage) { _, chapters -> found += chapters }) break
                change { state ->
                    val failed = state.failed.map { it.chapter.folder to it.chapter.name }
                    state.copy(
                        scanAgain = false,
                        left = found.filterNot { it.folder to it.name in failed }.smallestFirst(),
                    )
                }
                continue
            }
            _share.value = 0f
            val outcome = converter.convert(chapter) { if (it - _share.value >= 0.01f) _share.value = it }
            if (outcome != Outcome.Done && reachable() != storage) break
            change(soon = true) { state ->
                val rest = state.copy(left = state.left.drop(1))
                when (outcome) {
                    Outcome.Done -> rest.copy(done = state.done + 1)

                    Outcome.Gone -> rest.copy(done = state.done + 1, scanAgain = true)

                    is Outcome.Failed ->
                        rest.copy(failed = state.failed + FailedChapter(chapter, outcome.reason, outcome.needed))
                }
            }
        }
        val other = reachable()
        if (other == null || other.key == _state.value.storage) return End.LOST
        scan(other)
        return End.OFF
    }

    private suspend fun scan(storage: Storage) {
        if (_state.value.storage != storage.key) {
            change { OldMusicState(if (it.phase == Phase.LATER) Phase.LATER else Phase.ASK, storage.key) }
        }
        val whole = eachFolder(storage, after = _state.value.scannedTo) { folder, chapters ->
            change(soon = true) { it.copy(scannedTo = folder, left = it.left + chapters) }
        }
        if (whole) change { it.copy(scanned = true, scannedTo = null, left = it.left.smallestFirst()) }
    }

    /** Hands [block] the old chapters of each series folder, by name [after] that one; false when the storage went. */
    private suspend fun eachFolder(
        storage: Storage,
        after: String? = null,
        block: (String, List<OldChapter>) -> Unit,
    ): Boolean {
        val series = folders(storage.downloads).flatMap { source ->
            fs.child(storage.downloads, source)?.let(::folders).orEmpty().map { FolderRef(source, it) }
        }
        val local = storage.local?.let(::folders).orEmpty().map(FolderRef::local)
        (series + local).map { "${it.source}/${it.series}" to it }.sortedBy { it.first }
            .filter { after == null || it.first > after }
            .forEach { (name, ref) ->
                val chapters = converter.find(ref)
                if (chapters == null && reachable() != storage) return false
                block(name, chapters.orEmpty())
            }
        return reachable() == storage
    }

    private fun folders(parent: String): List<String> = (fs.list(parent) as? Listing.Listed)?.nodes.orEmpty()
        .filter { it.isDirectory && !it.name.startsWith('.') }
        .map { it.name }

    private fun reachable(): Storage? = storage()?.takeIf { fs.list(it.downloads) is Listing.Listed }

    /** Folders, which take no room and no time, before CBZs. */
    private fun List<OldChapter>.smallestFirst() = sortedBy { it.size }

    private fun read(): OldMusicState = try {
        if (file.exists()) json.decodeFromString(file.readText()) else OldMusicState()
    } catch (e: Exception) {
        logcat(LogPriority.WARN, e) { "Couldn't read how far converting old music is" }
        OldMusicState()
    }

    @Synchronized
    private fun save() {
        savedAt = System.nanoTime()
        try {
            val part = File(file.path + ".part")
            part.writeText(json.encodeToString(_state.value))
            if (!part.renameTo(file)) part.delete()
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Couldn't write how far converting old music is" }
        }
    }

    private companion object {
        const val SAVE_EVERY_NANOS = 5_000_000_000L
        val json = Json { ignoreUnknownKeys = true }
    }
}
