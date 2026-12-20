package neiro.downloads

import android.content.Context
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.loader.ArchivePageLoader
import eu.kanade.tachiyomi.ui.reader.loader.PageLoader
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import mihon.core.archive.archiveReader
import neiro.bgm.ChapterAudioSupport
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.system.ImageUtil
import tachiyomi.i18n.MR

/**
 * The pages of a chapter the source no longer lists, from its own download [file] (a cbz or a folder of images), as
 * Mihon's download loader reads them, music included.
 */
internal class KeptPageLoader(
    private val context: Context,
    private val file: UniFile,
    private val chapterAudio: ChapterAudioSupport,
) : PageLoader() {

    private var archivePageLoader: ArchivePageLoader? = null

    override var isLocal: Boolean = true

    override suspend fun getPages(): List<ReaderPage> {
        val pages = if (file.isFile) {
            ArchivePageLoader(file.archiveReader(context)).also { archivePageLoader = it }.getPages()
        } else {
            pageFiles().mapIndexed { index, page ->
                ReaderPage(index) { page.openInputStream() }.apply {
                    status = Page.State.Ready
                    // Offline music is matched to pages by file name
                    name = page.name
                }
            }
        }
        return chapterAudio.attachOffline(pages, file)
    }

    private suspend fun pageFiles(): List<UniFile> {
        val files = withContext(Dispatchers.IO) {
            file.listFiles().orEmpty().filter { it.isFile && ImageUtil.isImage(it.name) { it.openInputStream() } }
        }
        if (files.isEmpty()) throw Exception(context.stringResource(MR.strings.page_list_empty_error))
        return files.sortedBy { it.name }
    }

    override suspend fun loadPage(page: ReaderPage) {
        archivePageLoader?.loadPage(page)
    }

    override fun recycle() {
        super.recycle()
        archivePageLoader?.recycle()
    }
}
