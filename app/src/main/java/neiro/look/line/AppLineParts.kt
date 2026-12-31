package neiro.look.line

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.graphics.ColorUtils
import neiro.look.ActionStyle
import neiro.look.AppLookParts
import neiro.look.ArrivalPart
import neiro.look.BarMetrics
import neiro.look.BarSpots
import neiro.look.BarStyle
import neiro.look.ChapterNumber
import neiro.look.DownloadMark
import neiro.look.Foot
import neiro.look.HeaderTitle
import neiro.look.LineArrival
import neiro.look.LookChip
import neiro.look.LookReaderBars
import neiro.look.MainButton
import neiro.look.MarkShape
import neiro.look.NamedCover
import neiro.look.NumberText
import neiro.look.OpeningPart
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
import neiro.look.lookColors
import neiro.look.numberWidth
import neiro.look.titleSize
import neiro.ui.SheetInset
import tachiyomi.domain.manga.model.MangaCover as MangaCoverData

internal object AppLineParts : AppLookParts() {

    override val margin: Dp = LineMargin
    override val gap: Dp = 12.dp
    override val iconShape: Shape = RoundedCornerShape(28)

    @Composable
    override fun title(text: String, modifier: Modifier, onOneLine: Boolean) = Text(
        text = text,
        modifier = modifier.semantics { heading() },
        style = MaterialTheme.typography.headlineSmall,
        autoSize = titleSize(MaterialTheme.typography.headlineSmall),
        maxLines = if (onOneLine) 1 else 3,
        overflow = TextOverflow.Ellipsis,
    )

    @Composable
    override fun headerTitle(text: String) = HeaderTitle(
        style = MaterialTheme.typography.headlineSmall.copy(color = lookColors.ink, lineHeight = 1.1.em),
        largest = 44.sp,
    )

    @Composable
    override fun cover(cover: MangaCoverData, title: String, modifier: Modifier) = NamedCover(
        cover = cover,
        title = title,
        modifier = modifier,
        shape = LineCoverShape,
        style = { MaterialTheme.typography.titleSmall },
        blank = { lineBlank() },
    )

    @Composable
    override fun mainButton(button: MainButton, modifier: Modifier) = LineButton(
        text = button.together,
        color = button.container,
        onColor = button.content,
        onClick = button.onClick,
        modifier = modifier,
        enabled = button.enabled,
        hold = button.hold,
    )

    @Composable
    override fun secondButton(button: MainButton, modifier: Modifier) = LineButton(
        text = button.label,
        color = button.container,
        onColor = button.content,
        onClick = button.onClick,
        modifier = modifier,
        enabled = button.enabled,
        inRow = true,
        leading = button.leading,
    )

    @Composable
    override fun buttonBeside(side: @Composable () -> Unit, button: MainButton, modifier: Modifier) {
        val ground = lookColors.panel
        Box(contentAlignment = Alignment.CenterStart) {
            LineButton(
                text = button.together,
                color = button.container,
                onColor = button.content,
                onClick = button.onClick,
                modifier = modifier,
                startSide = 84.dp,
            )
            Box(Modifier.padding(start = margin - 12.dp).drawBehind { drawCircle(ground, 18.dp.toPx()) }) { side() }
        }
    }

    override val secondGround: Color
        @Composable get() = lerp(lookColors.bg, lookColors.ink, 0.16f)

    @Composable
    override fun rowButton(button: MainButton, modifier: Modifier) = LineButton(
        text = button.together,
        color = button.container,
        onColor = button.content,
        onClick = button.onClick,
        modifier = modifier,
        side = 20.dp,
        run = 20.dp,
        enabled = button.enabled,
        hold = button.hold,
        inRow = true,
    )

    @Composable
    override fun rowLine(height: () -> Int): Modifier {
        val rule = lookColors.rule
        val cross: DrawScope.() -> Float = { size.height - height() / 2f }
        return Modifier.meetsEdges(rule, cross = cross).drawBehind { restLine(0f, size.width, cross(), rule) }
    }

    @Composable
    override fun foot(foot: Foot, modifier: Modifier) = LineFoot(foot, modifier)

    override val isFootSolid: Boolean = false

    @Composable
    override fun coverProgress(share: Float) = lineCoverProgress(share)

    override val coverProgressHeight: Dp = CoverLine + LineThin

    @Composable
    override fun pictureEdge(edge: PictureEdge, share: Float, color: Color, side: Dp) =
        linePictureEdge(edge, share, color, side)

    @Composable
    override fun stripMark(place: Density.() -> Rect) = lineStripMark(place)

    override val stripFoot: Dp = 13.dp

    @Composable
    override fun trayEdge(spots: Density.() -> TraySpots) = lineTrayEdge(spots)

    override val trayReach: Dp = 6.dp

    @Composable
    override fun trayButton(button: MainButton, modifier: Modifier) = LineTrayButton(button, modifier)

    @Composable
    override fun rail(rail: Rail, x: Dp) = lineRail(rail, x)

    override val railRoom: Dp = 24.dp

    @Composable
    override fun sheetGroup(isFirst: Boolean): Modifier {
        val rule = lookColors.rule
        val edge = if (isFirst) {
            Modifier
        } else {
            Modifier.drawBehind {
                restLine(0f, size.width, LineThin.toPx() / 2, rule)
            }
        }
        return edge.padding(vertical = 4.dp)
    }

    override val thumbnailShape: Shape
        @Composable get() = RoundedCornerShape(8.dp)

    @Composable
    override fun chapterNumber(number: ChapterNumber) {
        val colors = lookColors
        // The line that swells there is far off
        val isColored = number.isHere && number.isRailAtEnd && isReadable(number.container, colors.bg)
        NumberText(number, if (isColored) number.container else colors.ink)
    }

    /** Beside the hook, or in line with the chapters' names. */
    @Composable
    override fun uploadStart(rail: Rail): Dp =
        if (rail.isAtEnd) margin + numberWidth() + 8.dp else margin + railRoom + UploadHook

    @Composable
    override fun upload(
        isShown: Boolean,
        rail: Rail,
        x: Dp,
        modifier: Modifier,
        content: @Composable RowScope.() -> Unit,
    ) = Row(
        modifier.then(lineRail(rail, x)).heightIn(min = 52.dp).padding(
            start = uploadStart(rail),
            end = margin - 8.dp + if (rail.isAtEnd) railRoom + UploadHook else 0.dp,
        ),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )

    /** The line, thick where there is something. */
    @Composable
    override fun coverage(runs: List<ClosedFloatingPointRange<Float>>, modifier: Modifier) =
        Spacer(modifier.height(6.dp).coverageBar(runs, lookColors.ink, lookColors.rule, rest = LineThin))

    @Composable
    override fun wordStyle(kind: WordKind) = WordStyle(
        text = if (kind ==
            WordKind.MINOR
        ) {
            MaterialTheme.typography.labelLarge
        } else {
            MaterialTheme.typography.titleMedium
        },
        picked = lookColors.ink,
        other = lookColors.mid,
        count = lookColors.accent,
        beside = WordGap / 2,
        start = (if (kind == WordKind.SHEET) SheetInset else LineMargin) - WordGap / 2,
        foot = if (kind == WordKind.MINOR) 0.dp else WordLine,
        note = MaterialTheme.colorScheme.error,
    )

    @Composable
    override fun wordTrack(kind: WordKind, spots: Density.() -> WordSpots) =
        lineWordTrack(kind == WordKind.MINOR, spots)

    @Composable
    override fun wordChip(word: LookChip, kind: WordKind) = LineSideWord(word, isEnd = kind == WordKind.LISTINGS)

    override fun tick() = lineTick()

    @Composable
    override fun downloadMark(): DownloadMark = downloads.of(lookColors)

    private val downloads = PerColors(::LineDownload)

    @Composable
    override fun pickedCover(draws: Boolean) = linePickedCover(draws)

    override val actionStyle: ActionStyle
        @Composable get() = ActionStyle(
            58.dp,
            top = FootTop,
            foot = FootUnder,
            lookColors.bg,
            MaterialTheme.typography.labelSmall,
        )

    @Composable
    override fun actionTrack(count: Int, floats: Boolean): Modifier = lineActionTrack(count, ActionStyle.SIDE)

    @Composable
    override fun actionsCome(isUnder: () -> Boolean, floats: Boolean, part: () -> Float): Modifier =
        lineActionsCome(isUnder, part)

    override fun actionsCover(part: () -> Float): Modifier = Modifier.graphicsLayer { alpha = lineBefore(part()) }

    override fun sunk(part: Float): Float = part

    @Composable
    override fun barStyle(metrics: BarMetrics) = BarStyle(
        height = metrics.icon + 40.dp,
        beside = 56.dp,
        picked = lookColors.bg,
        other = lookColors.mid,
        press = MarkShape(BeadOut, metrics.icon + BeadOver),
    )

    @Composable
    override fun barTrack(spots: () -> BarSpots, sunk: () -> Float) = lineBarTrack(spots, sunk)

    @Composable
    override fun sideStyle(): SideStyle {
        val colors = lookColors
        return SideStyle(
            place = LineType.group,
            view = MaterialTheme.typography.titleSmall,
            count = MaterialTheme.typography.bodySmall,
            placeColor = colors.mid,
            here = colors.ink,
            viewColor = colors.mid,
            marked = colors.ink,
            markedCount = colors.mid,
            markedNew = colors.accent,
        )
    }

    @Composable
    override fun sideTrack(spots: Density.() -> SideSpots) = lineSideTrack(spots)

    @Composable
    override fun seriesLink(label: String, onClick: () -> Unit, modifier: Modifier, leading: @Composable () -> Unit) =
        LineSeriesLink(label, onClick, modifier)

    @Composable
    override fun chip(chip: LookChip) = LineChip(chip)

    @Composable
    override fun editedWord(text: AnnotatedString, isOn: Boolean, isOwn: Boolean) = LineEditedWord(text, isOn, isOwn)

    @Composable
    override fun chipRow(): Modifier {
        val rule = lookColors.rule
        val line = with(LocalDensity.current) { MaterialTheme.typography.labelLarge.lineHeight.toDp() }
        // Where the words of the chips have theirs
        return Modifier.drawBehind {
            restLine(0f, size.width, center.y + (line / 2 + 5.dp).toPx(), rule)
        }
    }

    @Composable
    override fun opening(): OpeningPart {
        val colors = lookColors
        return remember(colors) { LineOpening(colors) }
    }

    @Composable
    override fun arrival(): ArrivalPart {
        val colors = lookColors
        return remember(colors) { LineArrival(colors) }
    }

    @Composable
    override fun readerBars(bars: LookReaderBars): Boolean {
        LineReaderBars(bars)
        return true
    }
}

/** How far an upload's words are from the line it hangs on. */
private val UploadHook = 22.dp

/** Text in [color] on [ground]. */
private fun isReadable(color: Color, ground: Color) =
    ColorUtils.calculateContrast(color.toArgb(), ground.toArgb()) >= 4.5
