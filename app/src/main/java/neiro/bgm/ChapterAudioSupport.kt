package neiro.bgm

import android.content.Context
import android.webkit.MimeTypeMap
import com.hippo.unifile.UniFile
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.domain.chapter.model.toSChapter
import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import logcat.LogPriority
import mihon.core.archive.archiveReader
import nl.adaptivity.xmlutil.serialization.XML
import tachiyomi.core.common.storage.extension
import tachiyomi.core.common.storage.nameWithoutExtension
import tachiyomi.core.common.util.system.logcat
import tachiyomi.core.metadata.comicinfo.COMIC_INFO_FILE
import tachiyomi.core.metadata.comicinfo.ComicInfo
import tachiyomi.core.metadata.comicinfo.pageIndexes
import tachiyomi.core.metadata.comicinfo.parseComicInfo
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.download.service.DownloadPreferences
import tachiyomi.source.local.LocalSource
import tachiyomi.source.local.io.Format
import java.io.InputStream
import java.util.Locale

/**
 * Everything background music needs from Mihon's page loaders and downloader, in one Neiro-owned
 * place: those classes only call in here, so a new Mihon version touching them merges with a few
 * hook lines instead of all of this.
 */
@Inject
@SingleIn(AppScope::class)
class ChapterAudioSupport(
    private val context: Context,
    val bgmCache: BgmCache,
    private val readerPreferences: ReaderPreferences,
    private val downloadPreferences: DownloadPreferences,
    private val xml: XML,
) {

    /**
     * Starts fetching the start of the track covering [page] in [scope], if the reader is going to play it; the rest
     * streams once it plays. Returns at once: the page loader moves on to the next pages while the track loads.
     *
     * Hung off page loading rather than scheduled separately so it follows the preload window the reader already
     * applies to images and stops with the loader's [scope]: by the time a cue is scrolled into, its track's start was
     * fetched alongside the pages around it.
     */
    fun preload(scope: CoroutineScope, page: ReaderPage, source: HttpSource) {
        if (!readerPreferences.bgmEnabled.get()) return
        val track = BgmTrack.online(page, source.id) ?: return
        scope.launch { bgmCache.warm(track, source) }
    }

    /**
     * Music files, also those of Neiro up to 0.21.3.45 (`bgm_…`, listed in `bgm.json`), which must not count as
     * downloaded pages.
     */
    fun isAudioFile(fileName: String): Boolean =
        fileName.startsWith(TRACK_PREFIX) || fileName.startsWith("bgm_") || fileName == "bgm.json"

    /** [attachOffline] for [chapter] if [source] is Local source, whose page loaders are Mihon's own. */
    fun attachLocal(pages: List<ReaderPage>, source: Source, chapter: Chapter): List<ReaderPage> {
        if (source !is LocalSource || !chapter.hasMusic) return pages
        return when (val format = source.getFormat(chapter.toSChapter())) {
            is Format.Directory -> attachOffline(pages, format.file)
            is Format.Archive -> attachOffline(pages, format.file)
            is Format.Epub -> pages
        }
    }

    /**
     * Pages of a chapter on disk, with the background music saved beside them attached again. A track that isn't saved
     * keeps only its key, so it streams.
     *
     * Almost no chapters have any, so a miss here must be silent and cheap. Past that point, a warning is worth it: a
     * list that won't parse or a track file that has gone missing has nothing in the UI to say why.
     */
    fun attachOffline(pages: List<ReaderPage>, chapterPath: UniFile?): List<ReaderPage> {
        val images = pages.filterNot { isAudioFile(it.name.orEmpty()) }
        // Checked before any I/O: a user with audio off should never pay for reading the list just for opening a
        // chapter.
        if (chapterPath == null || !readerPreferences.bgmEnabled.get()) return images
        try {
            if (chapterPath.isFile) {
                chapterPath.archiveReader(context).use { reader ->
                    // By base name, as a cbz can wrap its files in a top-level folder
                    val entries = reader.useEntries { entries ->
                        entries.filter { it.isFile }.map { it.name }.associateBy { it.substringAfterLast('/') }
                    }
                    attach(
                        images,
                        open = { name -> entries[name]?.let(reader::getInputStream) },
                        uriOf = { name -> entries[name]?.let { archiveTrackUri(chapterPath.uri, it) } },
                    )
                }
            } else {
                attach(
                    images,
                    open = { name -> chapterPath.findFile(name)?.openInputStream() },
                    uriOf = { name -> chapterPath.findFile(name)?.uri?.toString() },
                )
            }
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "[BGM] failed to read the music saved in $chapterPath" }
        }
        return images
    }

    private fun attach(pages: List<ReaderPage>, open: (String) -> InputStream?, uriOf: (String) -> String?) {
        val music = open(COMIC_INFO_FILE)?.use(xml::parseComicInfo)?.music
        music?.tracks.orEmpty().forEach { track ->
            val uri = track.file?.let(uriOf)
            if (uri == null) logcat(LogPriority.WARN) { "[BGM] no file of track ${track.key} (${track.file})" }
            track.pageIndexes().mapNotNull(pages::getOrNull).forEach { page ->
                page.musicKey = track.key ?: uri
                page.musicFile = uri
            }
        }
    }

    /**
     * Downloads the chapter's background music, if the source attached any, and returns what to list of it in the
     * chapter's ComicInfo.xml.
     *
     * A track that fails to download is logged and listed without a file rather than propagated: music is
     * secondary to the pages, and losing it must never fail an otherwise-complete chapter.
     *
     * @param tmpDir the temporary directory of the download.
     * @param download the download the pages belong to.
     * @param pageList the chapter's page list.
     */
    suspend fun download(tmpDir: UniFile, download: Download, pageList: List<Page>): ComicInfo.Music? {
        // Checked first, before any network I/O: a user with audio off must not pay for track
        // downloads they will never hear.
        // Two separate questions: whether the reader plays audio at all, and whether it is
        // worth the extra bytes in a download. Tracks add roughly a fifth to a chapter.
        if (!readerPreferences.bgmEnabled.get() || !downloadPreferences.downloadBgm.get()) return null

        val pagesByTrack = pageList.indices.filter { pageList[it].musicKey != null }.groupBy { pageList[it].musicKey }
        if (pagesByTrack.isEmpty()) return null
        val tracks = pagesByTrack.entries.mapIndexed { i, (key, pages) ->
            // The first page cueing it builds its request
            val track = BgmTrack.online(pageList[pages.first()], download.source.id)!!
            val name = "$TRACK_PREFIX%02d".format(Locale.ENGLISH, i + 1)
            ComicInfo.Track(key, store(track, download.source, tmpDir, name), pages.joinToString(","))
        }
        return ComicInfo.Music(tracks)
    }

    /** Saves [track] as [name] plus its type's extension and returns the file's name, or null when it fails. */
    private suspend fun store(track: BgmTrack, source: HttpSource, tmpDir: UniFile, name: String): String? = try {
        // tmpDir is reused across retries; a track already stored from a previous attempt shouldn't be re-fetched
        val stored = tmpDir.listFiles().orEmpty()
            .firstOrNull { it.nameWithoutExtension == name && it.extension != "tmp" }
        if (stored != null) {
            stored.name
        } else {
            tmpDir.findFile("$name.tmp")?.delete()
            val file = tmpDir.createFile("$name.tmp")!!
            try {
                // Read through the shared cache, so whatever of the track the reader already streamed
                // is not fetched a second time here. Streamed to the file, never held in memory.
                val mimeType = file.openOutputStream().use { bgmCache.copyTo(track, source, it) }
                val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType) ?: "audio"
                check(file.renameTo("$name.$extension")) { "Couldn't rename $name" }
            } catch (e: Throwable) {
                file.delete()
                throw e
            }
            // The storage provider may change the extension to match the file's type
            file.name
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        logcat(LogPriority.WARN, e) { "[BGM] failed to store track ${track.id}" }
        null
    }

    private companion object {
        /** Mihon's name for the tracks of a download. */
        const val TRACK_PREFIX = "music_"
    }
}
