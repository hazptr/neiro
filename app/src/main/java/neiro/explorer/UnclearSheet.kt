package neiro.explorer

import android.os.SystemClock
import android.text.format.Formatter
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.KeyboardArrowLeft
import mihon.icons.materialsymbols.rounded.KeyboardArrowRight
import mihon.icons.materialsymbols.rounded.Photo
import mihon.presentation.core.util.isTabletUi
import neiro.downloads.UnclearChoice
import neiro.look.AlertDialog
import neiro.look.Quiet
import neiro.look.Word
import neiro.look.appLook
import neiro.look.dotted
import neiro.look.isLow
import neiro.look.isWide
import neiro.look.lookColors
import neiro.look.lookCoverShape
import neiro.look.lookMotion
import neiro.look.wholeWindow
import neiro.network.OnReturn
import neiro.ui.MaterialHandle
import neiro.ui.RefreshLine
import neiro.ui.underClock
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.AdaptiveSheet
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import kotlin.time.Instant

/** The question [model] asks, as long as it asks one. */
@Composable
internal fun UnclearSheet(model: UnclearViewModel) {
    val state by model.state.collectAsStateWithLifecycle()
    val question = state.question ?: return
    var isDeleting by remember(question) { mutableStateOf(false) }
    AdaptiveSheet(
        isTabletUi = isTabletUi(),
        enableImplicitDismiss = true,
        onDismissRequest = model::close,
        maxWidth = unclearWidth(),
    ) {
        UnclearContent(
            state = state,
            date = model::date,
            onPick = model::give,
            onDelete = { isDeleting = it === question },
            onLeave = model::leave,
            onUndo = model::undo,
        )
    }
    if (isDeleting) {
        DeleteDialog(question.file.second, onDismiss = { isDeleting = false }) {
            isDeleting = false
            model.delete(question)
        }
    }
}

/** On a phone on its side the file stands beside its chapters. */
@Composable
internal fun unclearWidth(): Dp = if (isBeside()) 760.dp else 460.dp

@Composable
private fun isBeside(): Boolean = isLow() && isWide()

@Composable
private fun DeleteDialog(file: ExplorerChapter, onDismiss: () -> Unit, onDelete: () -> Unit) {
    val what = if (file.bytes >= 0) Formatter.formatShortFileSize(LocalContext.current, file.bytes) else file.title
    AlertDialog(
        onDismissRequest = onDismiss,
        text = { Text(stringResource(MR.strings.neiro_explorer_delete_size, what)) },
        confirmButton = { TextButton(onClick = onDelete) { Text(stringResource(MR.strings.action_delete)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(MR.strings.action_cancel)) } },
    )
}

/**
 * A file's page over the same page of every chapter it may be; a tap on one is the answer. What is done says which
 * question it was meant for: the last one can still be touched while the next takes its place.
 */
@Composable
internal fun UnclearContent(
    state: UnclearViewModel.State,
    date: (Instant) -> String,
    onPick: (UnclearQuestion, UnclearChoice) -> Unit,
    onDelete: (UnclearQuestion) -> Unit,
    onLeave: (UnclearQuestion) -> Unit,
    onUndo: (UnclearQuestion) -> Unit,
) {
    val question = state.question ?: return
    // Everything is where it was for the last file: a second tap isn't one to the question that just came
    val since = remember(question) { SystemClock.uptimeMillis() }
    val twice = LocalViewConfiguration.current.doubleTapTimeoutMillis
    fun ifSeen(act: () -> Unit) {
        if (SystemClock.uptimeMillis() - since >= twice) act()
    }
    // The first page is often a group's own, or the same cover each time
    var page by rememberSaveable { mutableIntStateOf(2) }
    val title = stringResource(MR.strings.neiro_unclear_which)
    val isTablet = isTabletUi()
    Column(
        Modifier
            .heightIn(max = if (isTablet) 620.dp else underClock())
            .windowInsetsPadding(
                WindowInsets.safeDrawing.only(if (isTablet) WindowInsetsSides.Vertical else WindowInsetsSides.Bottom),
            )
            .semantics { paneTitle = title },
    ) {
        if (isTablet) Spacer(Modifier.height(12.dp)) else MaterialHandle()
        Head(title, state) { ifSeen { onUndo(question) } }
        Crossfade(
            question,
            Modifier.weight(1f, fill = false),
            animationSpec = lookMotion.swap,
            label = "file",
        ) { shown ->
            Question(shown, page, { page = it }, date) { ifSeen { onPick(shown, it) } }
        }
        Foot(
            isWorking = state.isWorking || question.isLoading(),
            onDelete = { ifSeen { onDelete(question) } },
            onLeave = { ifSeen { onLeave(question) } },
        )
    }
}

/** Where in the round it is, and the way back. */
@Composable
private fun Head(title: String, state: UnclearViewModel.State, onUndo: () -> Unit) = Row(
    Modifier.fillMaxWidth().padding(start = appLook.margin, end = appLook.margin - WORD_EDGE).heightIn(min = 56.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f).padding(end = WORD_EDGE)) {
        Text(
            text = title,
            modifier = Modifier.semantics { heading() },
            color = lookColors.ink,
            style = appLook.fitted(MaterialTheme.typography.titleLarge, title),
        )
        val round = state.round
        val facts = listOfNotNull(
            stringResource(MR.strings.neiro_uploads_coverage, round.at + 1, round.files.size)
                .takeIf { round.files.size > 1 },
            stringResource(MR.strings.neiro_updates_failed).takeIf { state.hasFailed },
        )
        val (series, file) = round.file ?: return@Column
        val spoken = (facts + file.title + series.title).joinToString()
        if (facts.isNotEmpty()) {
            Quiet(
                facts.dotted(),
                Modifier.semantics {
                    contentDescription = spoken
                    liveRegion = LiveRegionMode.Polite
                },
            )
        }
    }
    if (state.round.canUndo) {
        Word(stringResource(MR.strings.neiro_action_undo), onUndo, color = lookColors.accent)
    }
}

@Composable
private fun UnclearQuestion.isLoading(): Boolean {
    val isLoading by remember(this) { derivedStateOf { pages.isLoading || choices.any { it.pages.isLoading } } }
    return isLoading
}

/** The file stays over its chapters, or beside them; only where neither has the room it scrolls away with them. */
@Composable
private fun Question(
    question: UnclearQuestion,
    page: Int,
    onPage: (Int) -> Unit,
    date: (Instant) -> String,
    onPick: (UnclearChoice) -> Unit,
) {
    val shown = question.shown(page)
    val file = @Composable { modifier: Modifier -> FileRow(question, shown, onPage, date, modifier) }
    val chapters = @Composable { modifier: Modifier, first: (@Composable () -> Unit)? ->
        LazyColumn(modifier, contentPadding = PaddingValues(top = 4.dp)) {
            first?.let { item(key = "file") { it() } }
            item(key = "trouble") { Trouble(question.choices.map { it.pages }) }
            items(question.choices, key = { it.of.chapter.id }) { ChoiceRow(it, shown) { onPick(it.of) } }
        }
    }
    when {
        isBeside() -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            file(Modifier.weight(1f).verticalScroll(rememberScrollState()))
            chapters(Modifier.weight(1f), null)
        }

        wholeWindow().height >= 600.dp -> Column {
            file(Modifier)
            Rule()
            chapters(Modifier.weight(1f, fill = false), null)
        }

        else -> chapters(Modifier) {
            Column {
                file(Modifier)
                Rule()
            }
        }
    }
}

@Composable
private fun Rule(modifier: Modifier = Modifier) =
    Spacer(modifier.fillMaxWidth().height(1.dp).background(lookColors.rule))

@Composable
private fun FileRow(
    question: UnclearQuestion,
    page: Int,
    onPage: (Int) -> Unit,
    date: (Instant) -> String,
    modifier: Modifier,
) {
    val (series, file) = question.file
    val pages = question.pages
    Row(
        modifier.padding(horizontal = appLook.margin).padding(top = 8.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        PagePicture(pages, page)
        Column(
            Modifier.weight(1f).heightIn(min = pictureSize().height),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                Title(file.title, maxLines = 2)
                Quiet(series.title, maxLines = 2)
                Facts(pages.date?.let(date), pages.count)
            }
            // Of a file that can't be read there is nothing to turn
            if (pages.count != null || !pages.hasFailed) Turn(page, pages.count, onPage)
        }
    }
}

@Composable
private fun Title(text: String, maxLines: Int, isOff: Boolean = false) = Text(
    text = text,
    color = if (isOff) lookColors.mid else lookColors.ink,
    style = appLook.fitted(MaterialTheme.typography.titleMedium, text),
    maxLines = maxLines,
    overflow = TextOverflow.Ellipsis,
)

@Composable
private fun Facts(date: String?, pages: Int?) {
    val facts = listOfNotNull(date, pages?.let { pluralStringResource(MR.plurals.pref_pages, it, it) })
    if (facts.isNotEmpty()) Quiet(facts.dotted(), maxLines = 2)
}

/** To the pages before and after, in all pictures at once. */
@Composable
private fun Turn(page: Int, count: Int?, onPage: (Int) -> Unit) = Row(
    // The arrows, not the room around them, stand under the words and at the picture's foot
    Modifier.offset(x = -ARROW_EDGE).layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        layout(placeable.width, placeable.height - ARROW_FOOT.roundToPx()) { placeable.place(0, 0) }
    },
    verticalAlignment = Alignment.CenterVertically,
) {
    val towards = Modifier.scale(if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f, 1f)
    IconButton(onClick = { onPage(page - 1) }, enabled = page > 1, colors = arrowColors()) {
        Icon(MaterialSymbols.Rounded.KeyboardArrowLeft, stringResource(MR.strings.spen_previous_page), towards)
    }
    Text(
        text = stringResource(MR.strings.neiro_unclear_page, page),
        modifier = Modifier.widthIn(min = with(LocalDensity.current) { (60 * fontScale).dp }),
        color = lookColors.ink,
        style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
        textAlign = TextAlign.Center,
        maxLines = 1,
    )
    IconButton(onClick = { onPage(page + 1) }, enabled = count != null && page < count, colors = arrowColors()) {
        Icon(MaterialSymbols.Rounded.KeyboardArrowRight, stringResource(MR.strings.spen_next_page), towards)
    }
}

@Composable
private fun arrowColors() = IconButtonDefaults.iconButtonColors(contentColor = lookColors.ink)

/** Pages of chapters that didn't load, and again; by itself once there is a connection. */
@Composable
private fun Trouble(pages: List<ShownPages>) {
    val failed = pages.filter { it.canRetry }.ifEmpty { return }
    val retry = { failed.forEach(ShownPages::retry) }
    if (failed.any { (it.picture as? ShownPages.Picture.Failed)?.isOffline == true }) OnReturn(retry)
    Row(
        Modifier.fillMaxWidth().padding(start = appLook.margin, end = appLook.margin - WORD_EDGE).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Quiet(stringResource(MR.strings.neiro_live_failed), Modifier.weight(1f))
        Word(stringResource(MR.strings.action_retry), retry, color = lookColors.accent)
    }
}

@Composable
private fun ChoiceRow(choice: UnclearQuestion.Choice, page: Int, onClick: () -> Unit) {
    val chapter = choice.of.chapter
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = !choice.of.isDownloaded, role = Role.Button, onClick = onClick)
            .padding(horizontal = appLook.margin, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PagePicture(choice.pages, page)
        Column(Modifier.weight(1f)) {
            Title(choice.title.text(), maxLines = 2, isOff = choice.of.isDownloaded)
            choice.name?.let { Quiet(it, maxLines = 2) }
            Facts(choice.date.takeIf { choice.title !is ChoiceTitle.Date }, choice.pages.count)
            when {
                choice.of.isDownloaded -> Quiet(stringResource(MR.strings.label_downloaded))
                chapter.read -> Quiet(stringResource(MR.strings.neiro_unclear_read))
            }
        }
    }
}

@Composable
private fun ChoiceTitle.text(): String = when (this) {
    is ChoiceTitle.Number -> stringResource(MR.strings.display_mode_chapter, number)
    is ChoiceTitle.After -> stringResource(MR.strings.neiro_unclear_after, number)
    is ChoiceTitle.Date -> date
    is ChoiceTitle.Name -> name
}

/** Page [page] of [pages], which loads as long as this is there. */
@Composable
private fun PagePicture(pages: ShownPages, page: Int) {
    val wanted by rememberUpdatedState(page)
    LaunchedEffect(pages, pages.tries) { pages.follow(snapshotFlow { wanted }) }
    Box(
        Modifier
            .size(pictureSize())
            .clip(lookCoverShape(MaterialTheme.shapes.small))
            .background(lookColors.ink.copy(alpha = 0.09f))
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        when (val picture = pages.picture) {
            ShownPages.Picture.None -> Unit

            is ShownPages.Picture.Shown -> Image(
                bitmap = picture.image,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                alignment = Alignment.TopCenter,
                contentScale = ContentScale.Crop,
            )

            is ShownPages.Picture.Failed ->
                Icon(MaterialSymbols.Rounded.Photo, contentDescription = null, tint = lookColors.mid)
        }
    }
}

@Composable
private fun pictureSize(): DpSize =
    if (wholeWindow().height < 700.dp) DpSize(72.dp, 102.dp) else DpSize(PICTURE_WIDTH.dp, 136.dp)

/** What else can be done with the file. The line over it moves while something loads. */
@Composable
private fun Foot(isWorking: Boolean, onDelete: () -> Unit, onLeave: () -> Unit) {
    Box(contentAlignment = Alignment.BottomCenter) {
        Rule()
        RefreshLine(isWorking)
    }
    Row(Modifier.padding(vertical = if (isLow()) 0.dp else 4.dp)) {
        val height: Dp = if (isLow()) 48.dp else 56.dp
        Word(stringResource(MR.strings.action_delete), onDelete, Modifier.weight(1f).heightIn(min = height))
        Word(stringResource(MR.strings.neiro_match_leave), onLeave, Modifier.weight(1f).heightIn(min = height))
    }
}

/** What a [Word] has beside it. */
private val WORD_EDGE = 12.dp

/** What an arrow has beside it, in its button. */
private val ARROW_EDGE = 14.dp
private val ARROW_FOOT = 10.dp
