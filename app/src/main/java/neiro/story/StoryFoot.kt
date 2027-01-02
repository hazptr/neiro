package neiro.story

import android.os.Build
import android.view.RoundedCorner
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.tappableElement
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import eu.kanade.presentation.components.DownloadDropdownMenu
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Download
import mihon.icons.materialsymbols.rounded.Favorite
import mihon.icons.materialsymbols.roundedfilled.Favorite
import neiro.chapters.rememberNearbyChapters
import neiro.look.CoverColors
import neiro.look.Foot
import neiro.look.FootSide
import neiro.look.Hold
import neiro.look.MainButton
import neiro.look.appLook
import neiro.look.hasColumns
import neiro.look.lookColors
import neiro.look.movingCoverColors
import neiro.place.SeriesStand
import neiro.selection.rememberPicking
import neiro.selection.untouched
import neiro.setup.GetSource
import neiro.setup.rememberGetSource
import neiro.ui.messagesOverThis
import neiro.uploads.ChapterUploads
import neiro.uploads.RAIL
import neiro.uploads.SameChapter
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.MangaCover
import tachiyomi.domain.manga.model.asMangaCover
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import kotlin.math.sqrt

/** Mihon's own button for reading is never shown. */
const val FOOT_READS = true

/** The bar at the page's foot: the library, reading, downloads. While selecting, the actions for that lie over it. */
@Composable
fun StoryFoot(story: Story, bar: SnackbarHostState) {
    val isSelecting = story.state.isAnySelected
    val picking = rememberPicking(isSelecting)
    val favorite = story.manga.favorite
    val actions = story.actions
    var downloads by remember { mutableStateOf(false) }
    val foot = Foot(
        start = FootSide(
            label = stringResource(if (favorite) MR.strings.in_library else MR.strings.action_add),
            icon = MaterialSymbols.Rounded.Favorite,
            activeIcon = MaterialSymbols.RoundedFilled.Favorite,
            onClick = actions.onLibrary,
            onLongClick = actions.onCategories,
            active = favorite,
        ),
        button = storyButton(story),
        text = when (story.model.stand?.kind) {
            // A few frames until it is known
            null -> ""

            SeriesStand.Kind.EMPTY -> withoutChapters(story)

            else -> stringResource(MR.strings.neiro_story_up_to_date)
        },
        end = actions.onDownload?.takeIf { story.state.chapters.isNotEmpty() }?.let { onDownload ->
            FootSide(
                label = stringResource(MR.strings.manga_download),
                icon = MaterialSymbols.Rounded.Download,
                onClick = { downloads = true },
                menu = {
                    DownloadDropdownMenu(
                        expanded = downloads,
                        onDismissRequest = { downloads = false },
                        onDownloadClicked = onDownload,
                    )
                },
            )
        },
        corner = cornerRoom(),
        rail = if (hasColumns()) story.view::rail else null,
        railStart = appLook.margin + RAIL,
        isAtEnd = story.isAtEnd,
        picking = picking::value,
        opening = SeriesOpening::overList,
    )
    // Beside the chapters it leaves them their side down to the screen's foot, all but dimmed under three buttons
    val sides = if (hasColumns()) {
        val buttons = WindowInsets.tappableElement
        val bg = lookColors.bg.copy(alpha = 0.8f)
        Modifier
            .drawBehind {
                val high = buttons.getBottom(this).toFloat()
                drawRect(bg, Offset(0f, size.height - high), Size(size.width, high))
            }
            .besideChapters(story.isAtEnd)
    } else {
        Modifier
    }
    Column(
        messagesOverThis()
            .onSizeChanged { story.view.footHeight = it.height }
            .then(sides)
            .untouched(isSelecting),
    ) {
        // Over what the foot has fade in above it
        OnListLine(story, bar, isHidden = isSelecting, Modifier.zIndex(1f))
        appLook.foot(
            foot,
            // What is behind it takes no taps through it
            Modifier.pointerInput(Unit) {}.windowInsetsPadding(
                pageInsets().only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
            ).fillMaxWidth(),
        )
    }
}

/** How much of the list's [foot] is out of it: what would lie behind the bar unseen isn't built. */
@Composable
fun hiddenFoot(foot: Dp): Dp = if (appLook.isFootSolid) foot else 0.dp

/** "40 hidden" for a series whose languages or groups are all hidden. */
@Composable
private fun withoutChapters(story: Story): String {
    val sheet = story.sheet.first
    val hidden = story.work.unlisted
    return when {
        story.state.chapters.isEmpty() && story.state.isRefreshingData -> ""

        hidden > 0 -> pluralStringResource(MR.plurals.neiro_languages_hidden, hidden, hidden)

        // Mihon doesn't hand out the chapters of hidden groups
        sheet.hiddenGroups.isNotEmpty() -> stringResource(MR.strings.neiro_uploads_is_hidden)

        else -> stringResource(MR.strings.neiro_live_no_chapters)
    }
}

/** How many chapters the list of [uploads] has in [mode] with none of them hidden. */
internal fun chaptersIn(uploads: List<Chapter>, mode: ChapterUploads.Mode): Int =
    if (mode == ChapterUploads.Mode.ONE_PER_CHAPTER) SameChapter.cells(uploads).size else uploads.size

@Composable
private fun storyButton(story: Story): MainButton? {
    val context = LocalContext.current
    val stand = story.model.stand ?: return null
    val onRead = { story.model.read(context) }
    val hold = rememberNearbyChapters(story.manga.id, onRead)
    val getSource = rememberGetSource(
        story.manga.source,
        story.manga.id,
        stand.opens?.id,
        onMigrate = story.actions.onMigrate,
        says = true,
    )
    val cover = story.manga.asMangaCover()
    if (getSource != null) return getSourceButton(getSource, movingCoverColors(cover))
    return readButton(stand, cover, hold, onRead)
}

/** What the round corners at the screen's foot take of each side, where the lowest words of the bar stand. */
@Composable
private fun cornerRoom(): Dp {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return 0.dp
    val density = LocalDensity.current
    // Only read again with other insets, as after a turn of the screen
    val foot = WindowInsets.navigationBars.getBottom(density) + with(density) { 6.dp.roundToPx() }
    val insets = LocalView.current.rootWindowInsets ?: return 0.dp
    val radius = listOf(RoundedCorner.POSITION_BOTTOM_LEFT, RoundedCorner.POSITION_BOTTOM_RIGHT)
        .maxOf { insets.getRoundedCorner(it)?.radius ?: 0 }
    val over = (radius - foot).coerceAtLeast(0).toFloat()
    return with(density) { (radius - sqrt(radius * radius - over * over)).toDp() }
}

/** The button that reads the series of [cover] on from where it [stand]s; null where there is nothing to read. */
@Composable
internal fun readButton(stand: SeriesStand, cover: MangaCover, hold: Hold? = null, onClick: () -> Unit): MainButton? {
    if (stand.isMissing) return notDownloadedButton()
    val number = stand.chapter?.let(::numberOf)
    val (label, together) = when (stand.kind) {
        SeriesStand.Kind.EMPTY, SeriesStand.Kind.UP_TO_DATE -> return null

        SeriesStand.Kind.FINISHED -> stringResource(MR.strings.neiro_story_read_again) to null

        SeriesStand.Kind.NOT_STARTED -> stringResource(MR.strings.neiro_story_read) to
            number?.let { stringResource(MR.strings.neiro_story_read_numbered, it) }

        SeriesStand.Kind.MIDDLE -> stringResource(MR.strings.neiro_home_continue) to
            number?.let { stringResource(MR.strings.neiro_home_continue_numbered, it) }
    }
    val colors = movingCoverColors(cover)
    return MainButton(
        label = label,
        number = number.takeIf { together != null },
        together = together ?: label,
        container = colors.container,
        content = colors.content,
        onClick = onClick,
        hold = hold,
    )
}

/** In the place of the button that would read, while the series' source isn't here. */
@Composable
internal fun getSourceButton(getSource: GetSource, colors: CoverColors): MainButton {
    val label = stringResource(getSource.label)
    return MainButton(
        label = label,
        number = null,
        together = label,
        container = colors.container,
        content = colors.content,
        onClick = getSource.get,
        enabled = !getSource.running,
    )
}

/** Where only downloaded chapters may be read and there is none. */
@Composable
internal fun notDownloadedButton(): MainButton {
    val label = stringResource(MR.strings.neiro_not_downloaded)
    val colors = lookColors
    return MainButton(
        label = label,
        number = null,
        together = label,
        container = lerp(colors.bg, colors.ink, 0.12f),
        content = colors.mid,
        onClick = {},
        enabled = false,
    )
}
