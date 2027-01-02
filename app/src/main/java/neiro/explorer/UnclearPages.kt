package neiro.explorer

import android.content.Context
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import dev.zacsweers.metro.Inject
import eu.kanade.domain.chapter.model.toSChapter
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import logcat.LogPriority
import mihon.data.cache.ChapterCache
import neiro.details.sourceTitle
import neiro.downloads.FilePages
import neiro.downloads.PageThumb
import neiro.downloads.StoredFolders
import neiro.downloads.UnclearChoice
import neiro.live.isSold
import neiro.network.Connection
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.source.service.SourceManager
import java.io.IOException
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

/** One file asked about: its series and itself, its pages, and the chapters it may be with theirs. */
internal class UnclearQuestion(val file: UnclearFile, val pages: ShownPages, val choices: List<Choice>) {

    /** [date]: when it came out, as the app writes dates. [name]: only where it tells the chapters apart too. */
    class Choice(
        val of: UnclearChoice,
        val title: ChoiceTitle,
        val name: String?,
        val date: String?,
        val pages: ShownPages,
    )

    /** The page to show when [page] is asked for: a file may have fewer. */
    fun shown(page: Int): Int = page.coerceAtMost(pages.count ?: page).coerceAtLeast(1)
}

/** The page of a file or chapter that is shown. It loads while [follow] runs, and has no picture after that. */
@Stable
internal class ShownPages(
    private val reader: Reader?,
    /** How long it is to stay on screen before it loads. */
    private val rest: Duration = Duration.ZERO,
    /** For pages from a site: what tells whether the connection is to blame. */
    private val connect: () -> Connection? = { null },
) {
    /** Where the pages come from. Both throw when that fails. */
    interface Reader {
        /** How many there are. */
        suspend fun open(): Int

        /** From 0; null for one that is no picture. */
        suspend fun page(at: Int): ImageBitmap?

        /** Of a file, once it is open. */
        val date: Instant? get() = null
    }

    sealed interface Picture {
        /** Not there yet, or there is no such page. */
        data object None : Picture
        data class Shown(val image: ImageBitmap) : Picture
        data class Failed(val isOffline: Boolean = false) : Picture
    }

    var count: Int? by mutableStateOf(null)
        private set
    var picture: Picture by mutableStateOf(if (reader == null) Picture.Failed() else Picture.None)
        private set
    var isLoading by mutableStateOf(false)
        private set
    val date: Instant? get() = if (count == null) null else reader?.date

    /** Goes up with each [retry], for whoever runs [follow]. */
    var tries by mutableIntStateOf(0)
        private set

    val hasFailed: Boolean get() = picture is Picture.Failed
    val canRetry: Boolean get() = hasFailed && reader != null

    /** The last pages shown, for a way back without waiting. */
    private val loaded = LinkedHashMap<Int, ImageBitmap>()

    fun retry() {
        if (!canRetry) return
        picture = Picture.None
        tries++
    }

    /** Shows the page [pages] says last, the first being 1. */
    suspend fun follow(pages: Flow<Int>) {
        val reader = reader ?: return
        try {
            delay(rest)
            if (count == null) load { count = reader.open() }
            val count = count ?: return
            pages.collectLatest { page ->
                loaded[page]?.let {
                    picture = Picture.Shown(it)
                    return@collectLatest
                }
                picture = Picture.None
                if (page > count) return@collectLatest
                load {
                    val image = reader.page(page - 1) ?: throw IOException("No picture")
                    if (loaded.size == KEPT) loaded.remove(loaded.keys.first())
                    loaded[page] = image
                    picture = Picture.Shown(image)
                }
            }
        } finally {
            loaded.clear()
            if (picture is Picture.Shown) picture = Picture.None
        }
    }

    private suspend fun load(block: suspend () -> Unit) {
        val connection = connect()
        isLoading = true
        try {
            block()
        } catch (e: Throwable) {
            // Also when cancelling failed a request with an exception of its own
            currentCoroutineContext().ensureActive()
            logcat(LogPriority.WARN, e) { "A page of an unclear download, or of a chapter it may be, didn't load" }
            picture = Picture.Failed(isOffline = connection?.isLost() == true)
        } finally {
            isLoading = false
        }
    }

    private companion object {
        const val KEPT = 3
    }
}

/** Finds the pages of unclear files and of the chapters they may be. */
@Inject
class UnclearPages(
    private val context: Context,
    private val provider: DownloadProvider,
    private val folders: StoredFolders,
    private val sourceManager: SourceManager,
    private val cache: ChapterCache,
) {
    private val width = (PICTURE_WIDTH * context.resources.displayMetrics.density).toInt()

    /** A few pages at a time are asked for at the sources. */
    private val asking = Semaphore(3)

    internal fun of(file: UnclearFile): ShownPages {
        val (series, chapter) = file
        return ShownPages(
            FileReader {
                val source = sourceManager.getOrStub(series.manga!!.source)
                val folder = provider.findMangaDir(series.manga.sourceTitle, source)?.let(folders::listed).orEmpty()
                (folder[chapter.file] ?: folder["${chapter.file}.cbz"])?.let { FilePages(context, it) }
            },
        )
    }

    /**
     * Of a downloaded chapter its file's; else the source's, if it is still there and the chapter isn't sold.
     * [isOneOfMany]: they scroll by, and are only loaded where the list comes to rest.
     */
    internal suspend fun of(choice: UnclearChoice, isOneOfMany: Boolean): ShownPages {
        val (manga, chapter) = choice
        val rest = if (isOneOfMany) 300.milliseconds else Duration.ZERO
        if (choice.isDownloaded) {
            val find = FileReader {
                val source = sourceManager.getOrStub(manga.source)
                provider.findChapterDir(chapter.name, chapter.scanlator, chapter.url, manga, source)
                    ?.let { FilePages(context, it) }
            }
            return ShownPages(find, rest)
        }
        val source = sourceManager.get(manga.source) as? HttpSource
        if (source == null || chapter.isSold(Clock.System.now())) return ShownPages(null)
        return ShownPages(SourceReader(source, chapter), rest) { Connection(context) }
    }

    private inner class FileReader(private val find: suspend () -> FilePages?) : ShownPages.Reader {
        private var pages: FilePages? = null
        override val date: Instant? get() = pages?.date

        override suspend fun open(): Int = withContext(Dispatchers.IO) {
            val file = find() ?: throw IOException("The file is gone")
            pages = file
            file.count
        }

        override suspend fun page(at: Int): ImageBitmap? = withContext(Dispatchers.IO) { pages!!.page(at, width) }
    }

    private inner class SourceReader(private val source: HttpSource, private val chapter: Chapter) :
        ShownPages.Reader {
        private var pages = emptyList<Page>()

        override suspend fun open(): Int = asked {
            pages = cache.getPageList(chapter) ?: source.getPageList(chapter.toSChapter())
            if (pages.isEmpty()) throw IOException("No pages")
            pages.size
        }

        override suspend fun page(at: Int): ImageBitmap? = asked {
            val page = pages[at]
            val url = page.imageUrl?.ifEmpty { null } ?: source.getImageUrl(page).also { page.imageUrl = it }
            val file = cache.getImageFile(url) ?: cache.putImage(url, source.getImage(page))
            file.inputStream().use { PageThumb.of(it, width) }
        }

        private suspend fun <T> asked(block: suspend () -> T): T =
            asking.withPermit { withContext(Dispatchers.IO) { block() } }
    }
}

/** How wide a page is shown, in dp. */
internal const val PICTURE_WIDTH = 96
