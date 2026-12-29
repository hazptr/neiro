package neiro.look

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import neiro.story.Word
import neiro.tray.TRAY_BUTTON
import tachiyomi.domain.manga.model.MangaCover

/**
 * What a look gives a screen, besides its colours, type and shapes ([LookStyle]) and the controls ([LookParts]).
 * A screen is laid out once and asks for these; a part gets data and never knows which screen it is on. All are
 * drawn in reading direction: mirrored in right-to-left layouts.
 */
internal abstract class Parts {

    /** The space at the sides of a page. */
    abstract val margin: Dp

    /** Between two covers. */
    abstract val gap: Dp

    /** [style] for [text], in another font where the look's lacks its letters. */
    @Composable
    open fun fitted(style: TextStyle, text: String): TextStyle = style

    /** A series' name, the largest text of a page; [onOneLine] where it gets no more. */
    @Composable
    abstract fun title(text: String, modifier: Modifier, onOneLine: Boolean)

    /** How [text], a series' name, is written at the top of its page. */
    @Composable
    abstract fun headerTitle(text: String): HeaderTitle

    @Composable
    abstract fun cover(cover: MangaCover, title: String, modifier: Modifier)

    /** An extension's or a store's icon. */
    abstract val iconShape: Shape

    /** The page's one large button, from edge to edge of the space it gets; keeps the [margin] itself. */
    @Composable
    abstract fun mainButton(button: MainButton, modifier: Modifier)

    /** Under a [mainButton], quieter: lower where the look has it so. Its ground is [secondGround]. */
    @Composable
    abstract fun secondButton(button: MainButton, modifier: Modifier)

    /** A [mainButton] with [side], 48 wide, on its line or a ground of its own at the start. */
    @Composable
    abstract fun buttonBeside(side: @Composable () -> Unit, button: MainButton, modifier: Modifier)

    open val secondGround: Color
        @Composable get() = lookColors.panel

    /** One of a row of [mainButton]s, from edge to edge of the space it gets. */
    @Composable
    abstract fun rowButton(button: MainButton, modifier: Modifier)

    /** How wide a [rowButton] is that has room for its chapter's number. */
    open val rowNumberFrom: Dp = 112.dp

    /** About what a series' name, its chapter and its [rowButton] take under its picture in Home's row. */
    open val rowNames: Dp = 96.dp

    /** Goes behind a row of [rowButton]s, whose [height] at its foot is read while drawing. */
    @Composable
    open fun rowLine(height: () -> Int): Modifier = Modifier

    /** The name over a [rowButton]. */
    open val rowTitle: TextStyle
        @Composable get() = MaterialTheme.typography.titleMedium

    /** The bar at a page's foot, from edge to edge: the main button with an action at either side. */
    @Composable
    abstract fun foot(foot: Foot, modifier: Modifier)

    /** Nothing shows through a [foot] that isn't beside the chapters. */
    open val isFootSolid: Boolean = true

    /** Goes on a line of a list that isn't one of its rows. */
    @Composable
    open fun line(): Modifier = Modifier

    /** Goes on a cover in the library: how much is read, 0 to 1, along its foot; nothing before the first chapter. */
    @Composable
    open fun coverProgress(share: Float): Modifier = Modifier

    /** What [coverProgress] takes of the cover. */
    open val coverProgressHeight: Dp = 0.dp

    /**
     * Goes on a picture that starts at the screen's top corner: its [edge] to the page, [share] of it read. The cover on
     * a [PictureEdge.HEADER] is at the start of what begins at [side].
     */
    @Composable
    abstract fun pictureEdge(edge: PictureEdge, share: Float, color: Color, side: Dp = 0.dp): Modifier

    /** Goes round a [pictureEdge] whose picture is still being drawn, where the edge can't be seen without it. */
    @Composable
    open fun pictureOutline(edge: PictureEdge): Modifier = Modifier

    /** How far the picture behind a series' cover goes down from the cover's top. */
    open val headerPicture: Dp = 76.dp

    /** How much of a picture [width] wide its [edge] takes off its foot at most. */
    open fun pictureCut(edge: PictureEdge, width: Dp): Dp = 0.dp

    /** Goes round a strip of covers: marks the one at [place], which is read while drawing, in pixels from the start. */
    @Composable
    abstract fun stripMark(place: Density.() -> Rect): Modifier

    /** What [stripMark] needs under the covers. */
    open val stripFoot: Dp = 0.dp

    /** One of a row of colors. */
    open val swatch: DpSize = DpSize(36.dp, 36.dp)

    open val swatchShape: Shape = CircleShape

    /** [stripMark] for a row of [swatch]es. */
    @Composable
    open fun swatchMark(place: Density.() -> Rect): Modifier = stripMark(place)

    /** What [swatchMark] needs under them. */
    open val swatchFoot: Dp get() = stripFoot

    /**
     * Goes on a tray, which opens under a row of covers: its ground, and the upper edge that points at the cover it is
     * of. [spots] is read while drawing. What reaches over it has [trayReach].
     */
    @Composable
    abstract fun trayEdge(spots: Density.() -> TraySpots): Modifier

    open val trayReach: Dp = 0.dp

    /** How much higher the edge of what unfolds is at the end than at the start, open by [share]. */
    open fun Density.unfoldLean(share: Float): Float = 0f

    /** The tray's [mainButton], from edge to edge of the space it gets. */
    @Composable
    abstract fun trayButton(button: MainButton, modifier: Modifier)

    /** At the foot of a tray that asks: [no], and the [trayButton] beside it, on which [modifier] goes. */
    @Composable
    open fun trayButtons(no: String, onNo: () -> Unit, button: MainButton, modifier: Modifier) =
        Row(Modifier.heightIn(min = TRAY_BUTTON), verticalAlignment = Alignment.CenterVertically) {
            Word(no, onNo, Modifier.offset(x = (-12).dp).widthIn(min = 72.dp))
            trayButton(button, modifier.weight(1f))
        }

    /** Quiet, and only as wide as its [label]; it stands at the page's margin. */
    @Composable
    open fun quietButton(label: String, hold: Hold?, onClick: () -> Unit) = Box(
        Modifier
            .padding(start = margin)
            .minimumInteractiveComponentSize()
            .clip(CircleShape)
            .background(quietGround)
            .combinedClickable(
                role = Role.Button,
                onLongClickLabel = hold?.label,
                onLongClick = hold?.run,
                onClick = onClick,
            )
            .heightIn(min = 44.dp)
            .padding(horizontal = 24.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = lookColors.ink, style = MaterialTheme.typography.titleMedium, maxLines = 1) }

    protected open val quietGround: Color
        @Composable get() = secondGround

    /** Goes on a list's row: the line that ties it to its neighbours, down its middle at [x] from its side. */
    @Composable
    open fun rail(rail: Rail, x: Dp): Modifier = Modifier

    /** What a [rail] needs beside the text of a row without a picture. */
    open val railRoom: Dp = 0.dp

    /** A chapter's number at the start of its row, as wide in every row. */
    @Composable
    abstract fun chapterNumber(number: ChapterNumber)

    /** Where the text of an [upload] with this [rail] starts, from the list's edge. */
    @Composable
    abstract fun uploadStart(rail: Rail): Dp

    /**
     * One of the uploads under a chapter, [isShown] when it is the one listed; its [rail] is at [x]. The [content] takes
     * its colour from around it.
     */
    @Composable
    abstract fun upload(
        isShown: Boolean,
        rail: Rail,
        x: Dp,
        modifier: Modifier,
        content: @Composable RowScope.() -> Unit,
    )

    /** Which parts of a series there are: [runs] of it, 0 to 1, lowest first. */
    @Composable
    abstract fun coverage(runs: List<ClosedFloatingPointRange<Float>>, modifier: Modifier)

    /** How [PlaceWords] are written. */
    @Composable
    abstract fun wordStyle(kind: WordKind): WordStyle

    /** Goes on a row of [PlaceWords]: what they stand on, and the mark of the one shown. [spots] is read while drawing. */
    @Composable
    abstract fun wordTrack(kind: WordKind, spots: Density.() -> WordSpots): Modifier

    /** What stands beside [PlaceWords] and isn't one of them, and the words where [WordStyle.isChips]. */
    @Composable
    open fun wordChip(word: LookChip, kind: WordKind) = chip(word)

    @Composable
    abstract fun chip(chip: LookChip)

    /** Goes on a row of [chip]s over a list, each on or off by itself: what they stand on. */
    @Composable
    open fun chipRow(): Modifier = Modifier

    /** Goes on one of the few groups in a sheet, [isFirst] or under another: the rule, panel or card that sets it apart. */
    @Composable
    abstract fun sheetGroup(isFirst: Boolean): Modifier

    /** Of the picture in a chapter's row. */
    open val thumbnailShape: Shape
        @Composable get() = MaterialTheme.shapes.extraSmall

    /** A row that leads on from a series' page; [leading] is drawn where its rows have pictures. */
    @Composable
    abstract fun seriesLink(label: String, onClick: () -> Unit, modifier: Modifier, leading: @Composable () -> Unit)

    /** Its tick; every call is another one. */
    abstract fun tick(): Tick

    @Composable
    abstract fun downloadMark(): DownloadMark

    /** How a cover shows that it is picked, over its picture: a rim of 3 dp and a tick. It [draws] the rim, or fades it in. */
    @Composable
    open fun pickedCover(draws: Boolean): PickMark {
        val colors = lookColors
        val shape = lookCoverShape(MaterialTheme.shapes.extraSmall)
        val disc = lookCoverShape(CircleShape)
        return remember(colors, shape, disc) {
            val tick = tick()
            overMark(LookMotion.SWAP_MS) { seen, _ ->
                drawOutline(shape.createOutline(size, layoutDirection, this), colors.accent, seen, Stroke(6.dp.toPx()))
                pickedTick(
                    tick,
                    disc.createOutline(discSize(), layoutDirection, this),
                    colors.accent,
                    colors.onAccent,
                    seen,
                )
            }
        }
    }

    @get:Composable
    abstract val actionStyle: ActionStyle

    /** Goes on a row of [count] actions for what is picked: what they stand on. It [floats] in place of tabs that do. */
    @Composable
    abstract fun actionTrack(count: Int, floats: Boolean): Modifier

    /**
     * Goes on all of these actions, as far as they are there: [part] is read while drawing. What [floats] has no ground;
     * else that is there from the start while tabs lie over them ([isUnder]), which go with [actionsCover].
     */
    @Composable
    abstract fun actionsCome(isUnder: () -> Boolean, floats: Boolean, part: () -> Float): Modifier

    /** Goes on the tabs: they give their place to such actions, or get it back. */
    abstract fun actionsCover(part: () -> Float): Modifier

    /** How far the mark of the tab shown has sunk into what it stands on, [part] of the way to such actions. */
    open fun sunk(part: Float): Float = 0f

    @Composable
    abstract fun barStyle(metrics: BarMetrics): BarStyle

    /**
     * Goes on the tabs' row: what they stand on, and the mark of the one shown. [spots] and how far that has [sunk] are
     * read while drawing.
     */
    @Composable
    abstract fun barTrack(spots: () -> BarSpots, sunk: () -> Float): Modifier

    @Composable
    abstract fun sideStyle(): SideStyle

    /** Goes on the bar at the side: its ground, edge and mark. [spots] is read while drawing. */
    @Composable
    abstract fun sideTrack(spots: Density.() -> SideSpots): Modifier
}

/** What holding something does; [label] says it to a screen reader. */
@Immutable
internal class Hold(val label: String, val run: () -> Unit)

/** [label] and the chapter's [number] apart, and both [together], for looks that write them as one. */
internal class MainButton(
    val label: String,
    val number: String?,
    val together: String,
    val container: Color,
    val content: Color,
    val onClick: () -> Unit,
    val enabled: Boolean = true,
    /** Null where holding does nothing. */
    val hold: Hold? = null,
    /** Before the words of a [Parts.secondButton]. */
    val leading: (@Composable () -> Unit)? = null,
)

/**
 * The middle of the cover a tray is of and of the tray's button, if it has one, in pixels from the start and the top. The
 * tray is open by [share]. One that [isRound] has no button, and what is in it is to be picked from.
 */
@Immutable
internal class TraySpots(
    val cover: Float,
    val button: Float?,
    val share: Float = 1f,
    val isRound: Boolean = false,
)

/**
 * [button] is null where there's nothing to press, and [text] says why. Without an [end] its side stays empty. [corner]
 * is what the screen's round corners take of each side. [rail] is null where no chapters are beside it; they are at its
 * end, or at its start when the series [isAtEnd]. How far the actions for what is picked have its place, [picking] says
 * while drawing.
 */
internal class Foot(
    val start: FootSide,
    val button: MainButton?,
    val text: String,
    val end: FootSide?,
    val corner: Dp = 0.dp,
    val rail: FootRail? = null,
    val isAtEnd: Boolean = false,
    val picking: () -> Float = { 0f },
) {
    /** At the foot of the series' side, one of its own sides within the page. */
    val isBeside: Boolean get() = rail != null
    val isStartInside: Boolean get() = isBeside && isAtEnd
    val isEndInside: Boolean get() = isBeside && !isAtEnd

    /** What the round corners take at its sides. */
    val startCorner: Dp get() = if (isStartInside) 0.dp else corner
    val endCorner: Dp get() = if (isEndInside) 0.dp else corner
}

/**
 * The line of the chapters beside a [Foot]: from the middle of the first row that has it to where it ends, up from the
 * screen's foot in negative pixels; infinite beyond the screen, null without rows. Changes with every frame that scrolls.
 */
internal typealias FootRail = () -> ClosedFloatingPointRange<Float>?

/** [menu] opens at it. While it is [active] it has [activeIcon], which lies over the other. */
internal class FootSide(
    val label: String,
    val icon: ImageVector,
    val activeIcon: ImageVector = icon,
    val onClick: () -> Unit,
    val onLongClick: (() -> Unit)? = null,
    val active: Boolean = false,
    val menu: @Composable () -> Unit = {},
)

/** A name of up to [lines], larger than its [style] says and up to [largest] where there is room. */
@Immutable
internal data class HeaderTitle(val style: TextStyle, val largest: TextUnit, val lines: Int = 3)

/**
 * The side of a picture that meets the page: its foot, or its end when the page stands beside it. [HEADER] is the foot of
 * the one behind a series' cover.
 */
internal enum class PictureEdge { FOOT, END, HEADER }

/**
 * Where a row's line goes: [above] and [below] its middle; [done] is read, [doneAbove] and [doneBelow] its neighbours.
 * [color] is the series'. [isAtEnd]: at the rows' end, everything the other way round.
 */
@Immutable
internal data class Rail(
    val above: Boolean,
    val below: Boolean,
    val done: Boolean = false,
    val doneAbove: Boolean = false,
    val doneBelow: Boolean = false,
    val mark: RailMark = RailMark.NONE,
    val color: Color = Color.Unspecified,
    val isAtEnd: Boolean = false,
)

/** A row's sides: the look's margin, or [end], and the room of the line, which [isAtEnd] or at the start. */
@Composable
internal fun Modifier.besideRail(isAtEnd: Boolean, end: Dp = appLook.margin): Modifier {
    val look = appLook
    val room = look.railRoom
    return padding(
        start = if (isAtEnd) look.margin else look.margin + room,
        end = if (isAtEnd) end + room else end,
    )
}

/**
 * What a row's line does there: reading goes on [HERE], a [GAP] where chapters are missing, or an upload off to the side
 * ([BRANCH]), the one listed [PICKED].
 */
internal enum class RailMark { NONE, HERE, GAP, BRANCH, PICKED }

/** [text] is null for a chapter without a number. Where reading goes on ([isHere]), [share] of it is read. */
@Immutable
internal class ChapterNumber(
    val text: String?,
    val isQuiet: Boolean,
    val isHere: Boolean = false,
    val share: Float = 0f,
    val container: Color = Color.Unspecified,
    val content: Color = Color.Unspecified,
    val isRailAtEnd: Boolean = false,
)

/**
 * The actions for what is picked at a page's foot: as high as its [Foot], with [top] and [foot] over and under them. One
 * that is held shows its [name], on their [ground].
 */
@Immutable
internal class ActionStyle(val height: Dp, val top: Dp, val foot: Dp, val ground: Color, val name: TextStyle) {
    companion object {
        /** At their sides. */
        val SIDE = 8.dp
        val MAX_WIDTH = 600.dp
    }
}

/** The bar's sizes as set by the user. */
@Immutable
internal data class BarMetrics(val icon: Dp, val touch: Dp, val label: TextStyle)

/**
 * [padding] is over and under the tabs, [margin] at their sides; [beside] is what the mark of the tab shown takes at
 * the sides of its icon and name, together; a touch fills [press].
 */
@Immutable
internal data class BarStyle(
    val height: Dp,
    val beside: Dp,
    val picked: Color,
    val other: Color,
    val press: Shape,
    val margin: Dp = 0.dp,
    val padding: Dp = 0.dp,
    val maxWidth: Dp = Dp.Infinity,
    /** Over the page, clear of its sides and foot; else it has the page's ground, from side to side. */
    val floats: Boolean = false,
    /** The mark has the accent: what is new gets the colors of the tab shown there, or it wouldn't be seen. */
    val hasAccentMark: Boolean = false,
)
