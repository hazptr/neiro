package neiro.pictures

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.awaitCancellation
import neiro.downloads.FolderRef
import neiro.downloads.UnclearChoice
import neiro.explorer.ChoiceTitle
import neiro.explorer.ExplorerChapter
import neiro.explorer.ExplorerRow
import neiro.explorer.ExplorerSeries
import neiro.explorer.ExplorerStatus
import neiro.explorer.ShownPages
import neiro.explorer.SourceState
import neiro.explorer.UnclearAnswer
import neiro.explorer.UnclearContent
import neiro.explorer.UnclearFile
import neiro.explorer.UnclearFiles
import neiro.explorer.UnclearQuestion
import neiro.explorer.UnclearRound
import neiro.explorer.UnclearRow
import neiro.explorer.UnclearViewModel
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import java.io.IOException
import kotlin.random.Random
import kotlin.time.Instant

// Unclear downloads: the row over Manage downloads' list, and what its sheet asks

private fun file(name: String, series: Manga = Shelf.reading): UnclearFile {
    val file = ExplorerChapter(name, null, ExplorerStatus.NONE, bytes = 14_000_000)
    return ExplorerSeries(
        ref = FolderRef("Shelf (EN)", series.title),
        title = series.title,
        sourceName = "Shelf",
        source = SourceState.INSTALLED,
        manga = series,
        status = ExplorerStatus.NONE,
        chapters = listOf(file),
    ) to file
}

/** [count] pages, those of chapter [seed]. */
private class Drawing(private val seed: Int, private val count: Int, override val date: Instant? = null) :
    ShownPages.Reader {
    override suspend fun open() = count
    override suspend fun page(at: Int): ImageBitmap {
        val bitmap = Bitmap.createBitmap(300, 450, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        val random = Random(seed * 100 + at)
        repeat(3) { row ->
            val split = 60f + random.nextInt(180)
            listOf(15f to split - 6, split + 6 to 285f).forEach { (from, to) ->
                val grey = 40 + random.nextInt(170)
                val paint = Paint().apply { color = Color.rgb(grey, grey, grey) }
                canvas.drawRect(from, 15f + row * 142, to, 145f + row * 142, paint)
            }
        }
        return bitmap.asImageBitmap()
    }
}

private object Never : ShownPages.Reader {
    override suspend fun open(): Int = awaitCancellation()
    override suspend fun page(at: Int): ImageBitmap = awaitCancellation()
}

private object Broken : ShownPages.Reader {
    override suspend fun open(): Int = throw IOException("Offline")
    override suspend fun page(at: Int): ImageBitmap? = null
}

private fun choice(
    id: Int,
    title: ChoiceTitle,
    date: String?,
    reader: ShownPages.Reader?,
    isRead: Boolean = false,
    isDownloaded: Boolean = false,
    name: String? = null,
) = UnclearQuestion.Choice(
    of = UnclearChoice(
        Shelf.reading,
        Chapter.create().copy(id = id.toLong(), name = "Extra", read = isRead),
        isDownloaded,
    ),
    title = title,
    name = name,
    date = date,
    pages = ShownPages(reader),
)

private fun after12(online: ShownPages.Reader?, other: ShownPages.Reader? = online) = listOf(
    choice(1, ChoiceTitle.After("12"), "3/4/25", online),
    choice(2, ChoiceTitle.After("30"), "11/2/25", other),
)

@Composable
private fun Asked(
    file: UnclearFile,
    pages: ShownPages.Reader?,
    choices: List<UnclearQuestion.Choice>,
    of: Int = 12,
    at: Int = 0,
    hasFailed: Boolean = false,
) {
    val state = remember {
        val answers = (0..<at).map { it to UnclearAnswer.MATCHED }
        UnclearViewModel.State(
            round = UnclearRound(List(of) { file }, at, answers),
            question = UnclearQuestion(file, ShownPages(pages), choices),
            hasFailed = hasFailed,
        )
    }
    UnclearContent(state, date = { "3/6/25" }, onPick = { _, _ -> }, onDelete = {}, onLeave = {}, onUndo = {})
}

private val drawn = Drawing(1, 18, Shelf.now)

@Composable
internal fun UnclearAsked() = Asked(file("Extra"), drawn, remember { after12(Drawing(1, 18), Drawing(2, 9)) })

@Composable
internal fun UnclearThree() = Asked(
    file("Side Story"),
    drawn,
    remember {
        listOf(
            choice(1, ChoiceTitle.After("14"), "3/5/25", Drawing(1, 11), isRead = true),
            choice(2, ChoiceTitle.After("15"), "3/5/25", Drawing(2, 11), isDownloaded = true),
            choice(3, ChoiceTitle.After("38"), "6/9/26", Drawing(3, 12)),
        )
    },
    at = 1,
)

@Composable
internal fun UnclearDates() = Asked(
    file("Chapter 5"),
    drawn,
    remember {
        listOf(
            choice(1, ChoiceTitle.Date("9/12/25"), "9/12/25", Drawing(1, 23), isRead = true),
            choice(2, ChoiceTitle.Number("5"), "1/8/26", Drawing(2, 1), name = "The Lamp and What It Saw"),
        )
    },
    at = 3,
    hasFailed = true,
)

@Composable
internal fun UnclearLoading() = Asked(file("Extra"), drawn, remember { after12(Never) })

@Composable
internal fun UnclearOffline() = Asked(file("Extra"), drawn, remember { after12(Broken) })

/** The file can't be read, and the source is gone. */
@Composable
internal fun UnclearUnread() = Asked(file("Extra"), Broken, remember { after12(null) })

@Composable
internal fun UnclearLong() = Asked(
    file("Extra: What the Lamp Saw While the Whole Island Slept Through the Longest Night of the Year", Shelf.long),
    drawn,
    remember { after12(Drawing(1, 18), Drawing(2, 9)) },
)

@Composable
internal fun UnclearOne() = Asked(file("Notice"), Drawing(1, 2, Shelf.now), remember { after12(Drawing(1, 2)) }, of = 1)

@Composable
internal fun UnclearRows(isBusy: Boolean) =
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding()) {
        UnclearRow(UnclearFiles(List(7) { file("Extra") } + file("Notice", Shelf.long)), isBusy) {}
        listOf("Three Coats for Winter" to null, Shelf.long.title to "Not on source").forEach { (title, status) ->
            ExplorerRow(title, "Shelf · 212 chapters · 4.1 GB", status, selected = false)
        }
        ExplorerRow("Notice", "1 MB", "Unclear", selected = false)
    }
