package neiro.look.cut

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import neiro.look.ActionStyle
import neiro.look.AppLookParts
import neiro.look.ArrivalPart
import neiro.look.BarMetrics
import neiro.look.BarSpots
import neiro.look.BarStyle
import neiro.look.ChapterNumber
import neiro.look.CutArrival
import neiro.look.DownloadMark
import neiro.look.Foot
import neiro.look.HeaderTitle
import neiro.look.Hold
import neiro.look.LookChip
import neiro.look.LookReaderBars
import neiro.look.MainButton
import neiro.look.PerColors
import neiro.look.PictureEdge
import neiro.look.Rail
import neiro.look.SideSpots
import neiro.look.SideStyle
import neiro.look.TraySpots
import neiro.look.WordKind
import neiro.look.WordSpots
import neiro.look.WordStyle
import neiro.look.coverageBar
import neiro.look.fromStart
import neiro.look.lookColors
import neiro.look.onSpot
import neiro.tray.TRAY_BUTTON
import neiro.ui.SheetInset
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin
import tachiyomi.domain.manga.model.MangaCover as MangaCoverData

/** How steep the mark at the side is. */
private const val SIDE_RISE = 0.105f

internal object AppCutParts : AppLookParts() {

    override val margin: Dp = PageMargin
    override val gap: Dp = 8.dp
    override val iconShape: Shape = CutCornerShape(bottomStartPercent = 26)

    @Composable
    override fun fitted(style: TextStyle, text: String) = style.fitted(text)

    @Composable
    override fun title(text: String, modifier: Modifier, onOneLine: Boolean) =
        SeriesTitle(text, modifier, maxLines = if (onOneLine) 1 else 2)

    @Composable
    override fun headerTitle(text: String): HeaderTitle {
        val style = CutType.series.fitted(text)
        return HeaderTitle(
            style = style.copy(color = lookColors.ink, lineHeight = 1.06.em),
            largest = 54.sp * (style.fontSize.value / CutType.series.fontSize.value),
            lines = 2,
        )
    }

    @Composable
    override fun cover(cover: MangaCoverData, title: String, modifier: Modifier) = CutCover(cover, title, modifier)

    @Composable
    override fun mainButton(button: MainButton, modifier: Modifier) = CutMainButton(
        label = button.label,
        number = button.number,
        container = button.container,
        content = button.content,
        onClick = button.onClick,
        modifier = modifier.padding(horizontal = PageMargin).fillMaxWidth(),
        enabled = button.enabled,
        onLongClick = button.hold?.run,
        onLongClickLabel = button.hold?.label,
    )

    @Composable
    override fun secondButton(button: MainButton, modifier: Modifier) = CutMainButton(
        label = button.label,
        number = null,
        container = button.container,
        content = button.content,
        onClick = button.onClick,
        modifier = modifier.padding(horizontal = PageMargin).fillMaxWidth(),
        height = 48.dp,
        enabled = button.enabled,
        leading = button.leading,
    )

    @Composable
    override fun buttonBeside(side: @Composable () -> Unit, button: MainButton, modifier: Modifier) =
        Row(Modifier.padding(horizontal = PageMargin).height(56.dp), horizontalArrangement = gutterOf(56.dp)) {
            Box(
                Modifier.panel(lookColors.tone, start = false).fillMaxHeight().width(72.dp).padding(end = 8.dp),
                contentAlignment = Alignment.Center,
            ) { side() }
            CutMainButton(
                label = button.label,
                number = null,
                container = button.container,
                content = button.content,
                onClick = button.onClick,
                modifier = modifier.weight(1f),
                between = true,
            )
        }

    @Composable
    override fun rowButton(button: MainButton, modifier: Modifier) = CutMainButton(
        label = button.label,
        number = button.number,
        container = button.container,
        content = button.content,
        onClick = button.onClick,
        modifier = modifier.fillMaxWidth(),
        height = 48.dp,
        enabled = button.enabled,
        onLongClick = button.hold?.run,
        onLongClickLabel = button.hold?.label,
        // Alone it is in a narrow one
        style = CutType.heading.sized(if (button.number == null) 18.sp else 22.sp),
    )

    override val rowNumberFrom: Dp = 176.dp

    override val rowNames: Dp = 100.dp

    override val rowTitle: TextStyle
        @Composable get() = CutType.heading.sized(22.sp)

    @Composable
    override fun foot(foot: Foot, modifier: Modifier) = CutFoot(foot, modifier)

    @Composable
    override fun line() =
        Modifier.panel(lookColors.tone).heightIn(min = 30.dp).padding(horizontal = 16.dp, vertical = 4.dp)

    @Composable
    override fun coverProgress(share: Float): Modifier {
        if (share <= 0f) return Modifier
        val colors = lookColors
        return Modifier.splitFoot(share, 6.dp, colors.ink, colors.panel, ground = colors.bg)
    }

    override val coverProgressHeight: Dp = 6.dp + SplitGap

    @Composable
    override fun pictureEdge(edge: PictureEdge, share: Float, color: Color, side: Dp): Modifier =
        Modifier.clip(
            when (edge) {
                PictureEdge.FOOT, PictureEdge.HEADER -> LongCutShape
                PictureEdge.END -> remember { PanelShape(start = false) }
            },
        )

    /** The long cut, until there is a picture it cuts. */
    @Composable
    override fun pictureOutline(edge: PictureEdge): Modifier {
        val rule = lookColors.rule
        return Modifier.drawWithContent {
            drawContent()
            fromStart {
                val inset = 0.75.dp.toPx()
                val foot = size.height - inset
                val side = size.width - inset
                if (edge == PictureEdge.END) {
                    val lean = min(leanPx(size.height), size.width / 2)
                    drawLine(rule, Offset(side, 0f), Offset(side - lean, size.height), inset * 2)
                } else {
                    val end = Offset(size.width, foot - longCut(size.width.toDp()).toPx())
                    drawLine(rule, Offset(0f, foot), end, inset * 2)
                }
            }
        }
    }

    override val headerPicture: Dp = 84.dp

    override fun pictureCut(edge: PictureEdge, width: Dp): Dp = if (edge == PictureEdge.END) 0.dp else longCut(width)

    /** Ink round the inside of the cover. */
    @Composable
    override fun stripMark(place: Density.() -> Rect): Modifier {
        val colors = lookColors
        return Modifier.drawWithContent {
            drawContent()
            fromStart {
                // A gutter inside it, or it can't be seen on a cover as light as itself
                for ((color, width) in listOf(colors.bg to 6.dp, colors.ink to 4.dp)) {
                    val at = place().deflate(width.toPx() / 2)
                    drawRect(color, at.topLeft, at.size, style = Stroke(width.toPx()))
                }
            }
        }
    }

    override val swatch: DpSize = DpSize(44.dp, 36.dp)

    override val swatchShape: Shape = PanelShape()

    /** A bar under it. */
    @Composable
    override fun swatchMark(place: Density.() -> Rect): Modifier {
        val ink = lookColors.ink
        return Modifier.drawBehind {
            fromStart {
                val bar = Size(34.dp.toPx(), swatchFoot.toPx())
                drawRect(ink, Offset(place().center.x - bar.width / 2, size.height - bar.height), bar)
            }
        }
    }

    override val swatchFoot: Dp = 4.dp

    /** One panel; its upper edge has one leaning notch, up to the cover. */
    @Composable
    override fun trayEdge(spots: Density.() -> TraySpots): Modifier {
        val ground = lookColors.panel
        return Modifier.drawBehind {
            fromStart {
                val tray = spots()
                val at = tray.cover
                val reach = trayReach.toPx()
                val path = Path().apply {
                    moveTo(0f, 0f)
                    lineTo(at - reach * 1.6f, 0f)
                    lineTo(at + reach, -reach * tray.share)
                    lineTo(at + reach * 0.7f, 0f)
                    lineTo(size.width, 0f)
                    lineTo(size.width, size.height)
                    lineTo(0f, size.height)
                    close()
                }
                drawPath(path, ground)
            }
        }
    }

    override val trayReach: Dp = 14.dp

    /** Level at both ends of its way. */
    override fun Density.unfoldLean(share: Float): Float = 44.dp.toPx() * sin(PI.toFloat() * share)

    @Composable
    override fun trayButton(button: MainButton, modifier: Modifier) = CutMainButton(
        label = button.label,
        number = button.number,
        container = button.container,
        content = button.content,
        onClick = button.onClick,
        modifier = modifier.fillMaxWidth(),
        enabled = button.enabled,
        onLongClick = button.hold?.run,
        onLongClickLabel = button.hold?.label,
    )

    @Composable
    override fun trayButtons(no: String, onNo: () -> Unit, button: MainButton, modifier: Modifier) =
        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = gutterOf(TRAY_BUTTON)) {
            Box(
                Modifier
                    .clickable(role = Role.Button, onClick = onNo)
                    .panel(lookColors.tone, start = false)
                    .fillMaxHeight()
                    .widthIn(min = 96.dp)
                    .padding(start = 12.dp, end = 20.dp),
                contentAlignment = Alignment.Center,
            ) { Text(no, style = MaterialTheme.typography.labelLarge, maxLines = 1) }
            CutMainButton(
                label = button.label,
                number = null,
                container = button.container,
                content = button.content,
                onClick = button.onClick,
                modifier = modifier.weight(1f),
                height = TRAY_BUTTON,
                between = true,
                onLongClick = button.hold?.run,
                onLongClickLabel = button.hold?.label,
            )
        }

    /** From the screen's edge. */
    @Composable
    override fun quietButton(label: String, hold: Hold?, onClick: () -> Unit) = Box(
        Modifier
            .minimumInteractiveComponentSize()
            .panel(lookColors.tone, start = false)
            .combinedClickable(
                role = Role.Button,
                onLongClickLabel = hold?.label,
                onLongClick = hold?.run,
                onClick = onClick,
            )
            .heightIn(min = 44.dp)
            .padding(start = 30.dp, end = 34.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = lookColors.ink, style = CutType.heading.sized(18.sp), maxLines = 1) }

    @Composable
    override fun wordStyle(kind: WordKind) = WordStyle(
        text = if (kind == WordKind.MINOR) CutType.label else CutType.rowSmall,
        picked = lookColors.bg,
        other = lookColors.ink,
        count = lookColors.accent,
        beside = 14.dp,
        start = if (kind == WordKind.SHEET) SheetInset else PageMargin,
        gap = 8.dp,
        sideEnd = PageMargin,
    )

    @Composable
    override fun wordTrack(kind: WordKind, spots: Density.() -> WordSpots): Modifier {
        val colors = lookColors
        val high = if (kind == WordKind.MINOR) 30.dp else TabHeight
        return Modifier.drawBehind {
            fromStart {
                val at = spots()
                val top = (size.height - high.toPx()) / 2
                val foot = size.height - top
                val lean = leanOf(high).toPx()
                val gap = Gutter.toPx()
                val width = (at.to - at.from).coerceAtLeast(1f)
                clipRect(at.first, top, minOf(at.last, at.room), foot) {
                    drawRect(colors.tone)
                    if (!at.isShown) return@clipRect
                    // As in the bar: at the ends its slant is outside
                    val left = at.from - lean * (1 - (at.from - at.first) / width).coerceIn(0f, 1f)
                    val right = at.to + lean * (1 - (at.last - at.to) / width).coerceIn(0f, 1f)
                    drawPath(Path().apply { panel(left - gap, top, right + gap, foot, lean) }, colors.bg)
                    drawPath(Path().apply { panel(left, top, right, foot, lean) }, colors.ink)
                }
            }
        }
    }

    @Composable
    override fun chapterNumber(number: ChapterNumber) = CutNumber(number)

    @Composable
    override fun uploadStart(rail: Rail): Dp = margin + 74.dp

    /** Panels stacked under the chapter's name, the one listed in ink. */
    @Composable
    override fun upload(
        isShown: Boolean,
        rail: Rail,
        x: Dp,
        modifier: Modifier,
        content: @Composable RowScope.() -> Unit,
    ) {
        val colors = lookColors
        CompositionLocalProvider(LocalContentColor provides if (isShown) colors.bg else colors.ink) {
            Row(
                Modifier
                    .padding(start = uploadStart(rail) - 20.dp, end = 8.dp, bottom = 4.dp)
                    .panel(if (isShown) colors.ink else colors.tone)
                    .then(modifier)
                    .heightIn(min = 48.dp)
                    .padding(start = 20.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                content = content,
            )
        }
    }

    /** One panel, cut where something is missing; straight, or a long one would look like many. */
    @Composable
    override fun coverage(runs: List<ClosedFloatingPointRange<Float>>, modifier: Modifier) =
        Spacer(modifier.height(8.dp).coverageBar(runs, lookColors.ink, lookColors.tone, rest = 8.dp))

    override fun tick() = cutTick()

    @Composable
    override fun downloadMark(): DownloadMark = downloads.of(lookColors)

    private val downloads = PerColors(::CutDownload)

    override val actionStyle: ActionStyle
        @Composable get() = ActionStyle(56.dp, top = 5.dp, foot = 5.dp, lookColors.panel, CutType.label)

    @Composable
    override fun actionTrack(count: Int, floats: Boolean): Modifier = cutActionPanels(count)

    @Composable
    override fun actionsCome(isUnder: () -> Boolean, floats: Boolean, part: () -> Float): Modifier =
        Modifier.cutTo { if (isUnder()) 1f else part() }.background(lookColors.bg)

    override fun actionsCover(part: () -> Float): Modifier = Modifier.cutFrom(part)

    @Composable
    override fun barStyle(metrics: BarMetrics) = BarStyle(
        height = metrics.touch + 8.dp,
        beside = leanOf(metrics.touch + 8.dp) + 24.dp,
        picked = lookColors.bg,
        other = lookColors.ink,
        press = PanelShape(),
        margin = 8.dp,
        padding = 5.dp,
        maxWidth = 600.dp,
    )

    @Composable
    override fun barTrack(spots: () -> BarSpots, sunk: () -> Float): Modifier {
        val colors = lookColors
        // Drawn once, not cut out again for every frame that scrolls behind it
        return Modifier.graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
            .background(colors.tone)
            .drawBehind {
                fromStart {
                    val at = spots()
                    val lean = leanOf(size.height.toDp()).toPx()
                    val gap = Gutter.toPx()

                    // At the bar's ends its slant is outside: nothing to lean against there
                    fun outside(room: Float) = (lean - room / 2).coerceAtLeast(0f)
                    val left = at.from - outside(at.from)
                    val right = at.to + outside(size.width - at.to)
                    drawPath(Path().apply { panel(left - gap, 0f, right + gap, size.height, lean) }, colors.bg)
                    drawPath(Path().apply { panel(left, 0f, right, size.height, lean) }, colors.ink)
                }
            }
    }

    @Composable
    override fun sideStyle(): SideStyle {
        val colors = lookColors
        return SideStyle(
            place = CutType.heading.sized(23.sp),
            view = CutType.rowSmall,
            count = CutType.small,
            placeColor = colors.ink,
            here = colors.ink,
            viewColor = colors.mid,
            marked = colors.bg,
            markedCount = colors.bg,
            markedNew = colors.bg,
        )
    }

    /** One tall panel; the row shown is cut out of it, its upper and lower side rising like a picture's long cut. */
    @Composable
    override fun sideTrack(spots: Density.() -> SideSpots): Modifier {
        val colors = lookColors
        return Modifier.drawBehind {
            drawRect(colors.bg)
            drawRect(colors.tone)
            fromStart {
                val at = spots()
                val middle = (at.inset + size.width) / 2
                val inside = 3.dp.toPx()
                onSpot(at) { row ->
                    fun cut(more: Float) = Path().apply {
                        val top = row.top + inside - more
                        val foot = row.foot - inside + more
                        moveTo(0f, top + middle * SIDE_RISE)
                        lineTo(size.width, top - (size.width - middle) * SIDE_RISE)
                        lineTo(size.width, foot - (size.width - middle) * SIDE_RISE)
                        lineTo(0f, foot + middle * SIDE_RISE)
                        close()
                    }
                    drawPath(cut(4.dp.toPx()), colors.bg)
                    drawPath(cut(0f), colors.ink)
                }
            }
        }
    }

    @Composable
    override fun sheetGroup(isFirst: Boolean): Modifier = Modifier
        .padding(top = if (isFirst) 0.dp else 8.dp)
        .background(lookColors.ink.copy(alpha = 0.07f), CoverCorners)
        .clip(CoverCorners)
        .padding(horizontal = 12.dp, vertical = 4.dp)

    @Composable
    override fun seriesLink(
        label: String,
        onClick: () -> Unit,
        modifier: Modifier,
        leading: @Composable () -> Unit,
    ) = CutLink(label, onClick, modifier)

    @Composable
    override fun chip(chip: LookChip) = CutChip(chip)

    @Composable
    override fun opening() = CutOpening

    @Composable
    override fun arrival(): ArrivalPart {
        val colors = lookColors
        return remember(colors) { CutArrival(colors) }
    }

    @Composable
    override fun readerBars(bars: LookReaderBars): Boolean {
        CutReaderBars(bars)
        return true
    }
}
