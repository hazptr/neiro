package neiro.oldmusic

import eu.kanade.tachiyomi.util.lang.compareToCaseInsensitiveNaturalOrder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import logcat.LogPriority
import neiro.downloads.FolderAt
import neiro.downloads.FolderRef
import neiro.downloads.Listing
import neiro.downloads.MoveFs
import neiro.downloads.SizeIndex
import nl.adaptivity.xmlutil.serialization.XML
import tachiyomi.core.common.util.system.ImageUtil
import tachiyomi.core.common.util.system.logcat
import tachiyomi.core.metadata.comicinfo.COMIC_INFO_FILE
import tachiyomi.core.metadata.comicinfo.ComicInfo
import tachiyomi.core.metadata.comicinfo.parseComicInfo
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal const val OLD_LIST = "bgm.json"

/** The new file, until it takes the old one's place. Both endings are ones the download index leaves out. */
internal const val NEW = ".new_tmp"

/** The old file, until the new one is in its place. */
internal const val OLD = ".old_tmp"

/** What a CBZ needs next to its own size. */
internal const val SPARE_BYTES = 50L * 1024 * 1024

/** The downloaded chapter [name] in the series folder [folder], a CBZ of [size] bytes or a folder (-1). */
@Serializable
internal data class OldChapter(val folder: FolderRef, val name: String, val size: Long = -1)

@Serializable
internal enum class Reason { SPACE, DAMAGED, WRITE }

internal sealed interface Outcome {
    data object Done : Outcome

    /** Deleted, moved or renamed meanwhile. */
    data object Gone : Outcome

    data class Failed(val reason: Reason, val needed: Long = 0) : Outcome
}

private class Unconverted(val reason: Reason, val needed: Long = 0, cause: Throwable? = null) :
    Exception(reason.name, cause)

/**
 * Turns `bgm.json` and its tracks into the music of ComicInfo.xml. `bgm.json` goes last, and each step takes what an
 * earlier run left, so a chapter can be stopped at any point and converted again.
 */
internal class MusicConverter(
    private val fs: MoveFs,
    private val files: OldMusicFiles,
    private val xml: XML,
    private val json: Json,
    private val isMusic: (String) -> Boolean,
    /** Runs a block holding a series folder's lock. */
    private val locked: suspend (FolderRef, suspend () -> Outcome) -> Outcome,
) {

    /** The old chapters in the series folder [ref]; null when it can't be read. */
    suspend fun find(ref: FolderRef): List<OldChapter>? = try {
        findIn(ref)
    } catch (e: Unconverted) {
        logcat(LogPriority.WARN, e) { "Couldn't look into ${ref.series}" }
        null
    }

    private suspend fun findIn(ref: FolderRef): List<OldChapter>? {
        val folder = when (val at = fs.folder(ref)) {
            is FolderAt.At -> at.uri
            FolderAt.Missing -> return emptyList()
            FolderAt.Failed -> return null
        }
        var nodes = (fs.list(folder) as? Listing.Listed ?: return null).nodes
        val left = nodes.map { it.name }.filter { it.endsWith(NEW) || it.endsWith(OLD) }
        if (left.isNotEmpty()) {
            val _ = locked(ref) {
                left.mapTo(HashSet()) { it.removeSuffix(NEW).removeSuffix(OLD) }.forEach {
                    val _ = settled(fs, folder, it)
                }
                Outcome.Done
            }
            nodes = (fs.list(folder) as? Listing.Listed ?: return null).nodes
        }
        return nodes.filter(SizeIndex::isChapter)
            .filter {
                currentCoroutineContext().ensureActive()
                if (it.isDirectory) isOldFolder(folder, it.name) else isOldArchive(folder, it.name)
            }
            .map { OldChapter(ref, it.name, it.size) }
    }

    private fun isOldFolder(folder: String, name: String): Boolean {
        val chapter = fs.child(folder, name) ?: return false
        return fs.probe(chapter, OLD_LIST) ?: (OLD_LIST in names(fs, chapter).orEmpty())
    }

    private fun isOldArchive(folder: String, name: String): Boolean = try {
        files.archive(folder, name).use { archive -> archive.entries.any { it.base == OLD_LIST } }
    } catch (e: Exception) {
        logcat(LogPriority.WARN, e) { "Couldn't look into $name" }
        false
    }

    /** Converts [chapter]; [onShare] hears how much of a CBZ is done. */
    suspend fun convert(chapter: OldChapter, onShare: (Float) -> Unit = {}): Outcome = try {
        if (chapter.size < 0) {
            // A few renames: finished even when stopped
            locked(chapter.folder) { withContext(NonCancellable) { convertFolder(chapter) } }
        } else {
            convertArchive(chapter, onShare)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        logcat(LogPriority.WARN, e) { "Couldn't convert the music of ${chapter.name}" }
        val failed = e as? Unconverted
        Outcome.Failed(failed?.reason ?: Reason.WRITE, failed?.needed ?: 0)
    }

    private fun convertFolder(chapter: OldChapter): Outcome {
        val series = uri(chapter.folder) ?: return Outcome.Gone
        val folder = fs.child(series, chapter.name) ?: return Outcome.Gone
        val fs = fs.batch()
        val names = settled(fs, folder, COMIC_INFO_FILE) ?: return Outcome.Gone
        if (OLD_LIST !in names) return Outcome.Done

        val info = if (COMIC_INFO_FILE in names) reading { bytes(files.open(folder, COMIC_INFO_FILE)) } else null
        if (!reading { hasMusic(info) }) {
            val order = if (chapter.folder.isLocal) naturally else naturalOrder()
            val pages = names.filter { isPage(it) { files.open(folder, it) } }.sortedWith(order)
            val music = reading { oldList(files.open(folder, OLD_LIST)) }.converted(pages) { old, new ->
                when {
                    new in names -> new
                    old in names -> if (fs.rename(folder, old, new)) new else throw Unconverted(Reason.WRITE)
                    fs.probe(folder, old) == true -> throw Unconverted(Reason.WRITE)
                    else -> null
                }
            }
            if (music.tracks.isNotEmpty()) {
                val text = reading { withMusic(info, music) }
                writing { files.write(folder, COMIC_INFO_FILE + NEW) { it.write(text) } }
                swap(fs, folder, COMIC_INFO_FILE, replaces = info != null)
            }
        }
        if (!fs.delete(folder, OLD_LIST)) throw Unconverted(Reason.WRITE)
        return Outcome.Done
    }

    private suspend fun convertArchive(chapter: OldChapter, onShare: (Float) -> Unit): Outcome {
        val name = chapter.name
        val series = uri(chapter.folder) ?: return Outcome.Gone
        val settled = locked(chapter.folder) {
            if (name in settled(fs, series, name).orEmpty()) Outcome.Done else Outcome.Gone
        }
        val size = sizeOf(series, name)
        if (settled == Outcome.Gone || size == null) return Outcome.Gone

        val context = currentCoroutineContext()
        var bytes = 0L
        val onBytes = { count: Int ->
            context.ensureActive()
            bytes += count
            // Read, written, read back
            onShare((bytes / (size * 3f)).coerceAtMost(1f))
        }
        val plan = try {
            reading { files.archive(series, name).use { plan(it, onBytes) } } ?: return Outcome.Done
        } catch (e: Unconverted) {
            if (isGone(series, name)) return Outcome.Gone
            throw e
        }
        val needed = size + SPARE_BYTES
        if (files.freeSpace(series, name)?.let { it < needed } == true) throw Unconverted(Reason.SPACE, needed)
        try {
            writing(needed) {
                files.archive(series, name).use { old ->
                    files.write(series, name + NEW) { write(old, plan, it, onBytes) }
                }
                val written = files.archive(series, name + NEW).use { new ->
                    new.entries.associateWith { sum(new.open(it), onBytes) }
                }
                check(written == plan.sums) { "$name read back differently" }
            }
            return locked(chapter.folder) {
                withContext(NonCancellable) {
                    if (sizeOf(series, name) == size && isOldArchive(series, name)) {
                        swap(fs, series, name, replaces = true)
                        Outcome.Done
                    } else {
                        val _ = fs.delete(series, name + NEW)
                        Outcome.Gone
                    }
                }
            }
        } catch (e: Throwable) {
            val _ = fs.delete(series, name + NEW)
            if (e is Unconverted && isGone(series, name)) return Outcome.Gone
            throw e
        }
    }

    /** What a CBZ becomes: [entries] by their new names, ComicInfo.xml's being [info], and what each holds. */
    private class Plan(val entries: Map<String, String>, val info: Pair<String, ByteArray>?, val sums: Map<String, Sum>)

    private data class Sum(val crc: Long, val size: Long)

    /** Null when there is nothing to convert. */
    private fun plan(archive: OldArchive, onBytes: (Int) -> Unit): Plan? {
        val entries = archive.entries
        // The last of a name, as the reader takes it
        val byName = entries.associateBy { it.base }
        val list = byName[OLD_LIST] ?: return null
        check(entries.distinct().size == entries.size) { "Two files of one name" }
        val infoEntry = byName[COMIC_INFO_FILE]
        val info = infoEntry?.let { bytes(archive.open(it)) }
        val renamed = HashMap<String, String>()
        var newInfo: Pair<String, ByteArray>? = null
        if (!hasMusic(info)) {
            val folder = list.removeSuffix(OLD_LIST)
            val pages = entries.filter { isPage(it) { archive.open(it) } }.sortedWith(naturally).map { it.base }
            val music = oldList(archive.open(list)).converted(pages) { old, new ->
                byName[old]?.let { entry -> renamed.getOrPut(entry) { entry.removeSuffix(old) + new }.base }
            }
            if (music.tracks.isNotEmpty()) {
                newInfo = (infoEntry ?: (folder + COMIC_INFO_FILE)) to withMusic(info, music)
            }
        }
        val rest = entries.filter { it != list && it != newInfo?.first }
        val kept = rest.associateBy { renamed[it] ?: it }
        check(kept.size == rest.size) { "A track's new name is taken" }
        val sums = kept.mapValues { (_, entry) -> sum(archive.open(entry), onBytes) }
        return Plan(kept, newInfo, sums + listOfNotNull(newInfo?.let { it.first to sum(it.second.inputStream()) }))
    }

    private fun write(old: OldArchive, plan: Plan, output: OutputStream, onBytes: (Int) -> Unit) {
        val zip = ZipOutputStream(output)
        zip.setMethod(ZipOutputStream.STORED)
        fun put(name: String, content: InputStream) {
            val sum = plan.sums.getValue(name)
            zip.putNextEntry(
                ZipEntry(name).apply {
                    size = sum.size
                    compressedSize = sum.size
                    crc = sum.crc
                },
            )
            content.eachChunk { chunk, count ->
                zip.write(chunk, 0, count)
                onBytes(count)
            }
            // Throws when that isn't what was read before
            zip.closeEntry()
        }
        plan.entries.forEach { (name, entry) -> put(name, old.open(entry)) }
        plan.info?.let { (name, content) -> put(name, content.inputStream()) }
        zip.finish()
    }

    private fun sum(content: InputStream, onBytes: (Int) -> Unit = {}): Sum {
        val crc = CRC32()
        var size = 0L
        content.eachChunk { chunk, count ->
            crc.update(chunk, 0, count)
            size += count
            onBytes(count)
        }
        return Sum(crc.value, size)
    }

    private fun isPage(entry: String, open: () -> InputStream) = !isMusic(entry.base) && ImageUtil.isImage(entry, open)

    private fun oldList(content: InputStream): LegacyStoredMusic =
        json.decodeFromString(bytes(content).decodeToString())

    /** The music for [pages], [file] giving each track's new file from the old one and the name it should get. */
    private fun LegacyStoredMusic.converted(pages: List<String>, file: (String, String) -> String?) = ComicInfo.Music(
        toMusic(pages).tracks.mapIndexed { i, track ->
            // As a download names a track whose type it isn't told
            track.copy(file = track.file?.let { file(it, "music_%02d.audio".format(Locale.ENGLISH, i + 1)) })
        },
    )

    private fun hasMusic(info: ByteArray?): Boolean =
        info != null && !xml.parseComicInfo(info.inputStream()).music?.tracks.isNullOrEmpty()

    /** ComicInfo.xml [info] with [music] put in, every other byte as it was. */
    private fun withMusic(info: ByteArray?, music: ComicInfo.Music): ByteArray {
        val text = (info ?: "<ComicInfo></ComicInfo>".toByteArray()).toString(Charsets.ISO_8859_1)
        val added = xml.encodeToString(ComicInfo.Music.serializer(), music).substringAfter("?>").trim()
            .toByteArray().toString(Charsets.ISO_8859_1)
        val end = text.lastIndexOf("</ComicInfo>")
        val new = if (end >= 0) {
            text.substring(0, end) + added + text.substring(end)
        } else {
            text.trimEnd().removeSuffix("/>") + ">" + added + "</ComicInfo>"
        }
        return new.toByteArray(Charsets.ISO_8859_1).also {
            check(xml.parseComicInfo(it.inputStream()).music == music) { "Music doesn't fit into ComicInfo.xml" }
        }
    }

    /** Puts `name.new_tmp` in the place of [name]; at every step one of them is there whole, for [settled] to find. */
    private fun swap(fs: MoveFs, folder: String, name: String, replaces: Boolean) {
        val done = (!replaces || fs.rename(folder, name, name + OLD)) &&
            fs.rename(folder, name + NEW, name) &&
            (!replaces || fs.delete(folder, name + OLD))
        if (done) return
        val _ = settled(fs, folder, name)
        throw Unconverted(Reason.WRITE)
    }

    /** Ends a [swap] of [name] that was cut short, and returns the names in [folder]; null when that is gone. */
    private fun settled(fs: MoveFs, folder: String, name: String): Set<String>? {
        val names = names(fs, folder) ?: return null
        if (name + OLD !in names && name + NEW !in names) return names
        if (name + OLD in names) {
            val ended = if (name in names) fs.delete(folder, name + OLD) else fs.rename(folder, name + OLD, name)
            if (!ended) throw Unconverted(Reason.WRITE)
        }
        if (name + NEW in names) {
            val _ = fs.delete(folder, name + NEW)
        }
        return names(fs, folder)
    }

    /** Null when [folder] is gone. */
    private fun names(fs: MoveFs, folder: String): Set<String>? = when (val listing = fs.list(folder)) {
        is Listing.Listed -> listing.nodes.mapTo(LinkedHashSet()) { it.name }
        Listing.Missing -> null
        Listing.Failed -> throw Unconverted(Reason.WRITE)
    }

    private fun sizeOf(folder: String, name: String): Long? =
        (fs.list(folder) as? Listing.Listed)?.nodes?.find { it.name == name }?.size

    private fun isGone(folder: String, name: String) =
        sizeOf(folder, name) == null && sizeOf(folder, name + OLD) == null

    private fun uri(ref: FolderRef): String? = (fs.folder(ref) as? FolderAt.At)?.uri

    private inline fun <T> reading(block: () -> T): T = attempt(block) { Unconverted(Reason.DAMAGED, cause = it) }

    private inline fun <T> writing(needed: Long = SPARE_BYTES, block: () -> T): T = attempt(block) { e ->
        val isFull = generateSequence<Throwable>(e) { it.cause }.any { it.message?.contains("ENOSPC") == true }
        if (isFull) Unconverted(Reason.SPACE, needed, e) else Unconverted(Reason.WRITE, cause = e)
    }

    private inline fun <T> attempt(block: () -> T, failed: (Exception) -> Unconverted): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        throw failed(e)
    }

    private companion object {
        val naturally = Comparator<String> { a, b -> a.compareToCaseInsensitiveNaturalOrder(b) }

        /** By name: a CBZ can wrap its files in a folder. */
        val String.base: String get() = substringAfterLast('/')

        fun bytes(content: InputStream): ByteArray = content.use { it.readBytes() }

        /** Reads only into the start of an array of its own ([neiro.bgm.WholeBufferReader] says why). */
        inline fun InputStream.eachChunk(block: (ByteArray, Int) -> Unit) = use {
            val chunk = ByteArray(64 * 1024)
            while (true) {
                val count = it.read(chunk)
                if (count < 0) break
                block(chunk, count)
            }
        }
    }
}
