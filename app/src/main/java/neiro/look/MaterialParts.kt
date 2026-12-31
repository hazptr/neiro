package neiro.look

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import neiro.selection.LocalTabsPlace
import tachiyomi.domain.manga.model.MangaCover as MangaCoverData

/** Material's own parts and distances: steps of 4 and 8, 16 at the sides of a page. */
internal object MaterialParts : AppLookParts() {

    override val margin: Dp = 16.dp
    override val gap: Dp = 12.dp
    override val iconShape: Shape = RoundedCornerShape(22)

    @Composable
    override fun title(text: String, modifier: Modifier, onOneLine: Boolean) = Text(
        text = text,
        modifier = modifier.semantics { heading() },
        style = MaterialTheme.typography.titleLarge,
        autoSize = titleSize(MaterialTheme.typography.titleLarge),
        maxLines = if (onOneLine) 1 else 3,
        overflow = TextOverflow.Ellipsis,
    )

    @Composable
    override fun headerTitle(text: String) = HeaderTitle(
        style = MaterialTheme.typography.titleLarge.copy(
            color = MaterialTheme.colorScheme.onBackground,
            lineHeight = 1.27.em,
        ),
        largest = 32.sp,
    )

    @Composable
    override fun cover(cover: MangaCoverData, title: String, modifier: Modifier) = NamedCover(
        cover = cover,
        title = title,
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        style = { MaterialTheme.typography.titleSmall },
        ground = MaterialTheme.colorScheme.surfaceVariant,
    )

    @Composable
    override fun mainButton(button: MainButton, modifier: Modifier) =
        MaterialButton(button, modifier.padding(horizontal = margin).fillMaxWidth())

    @Composable
    override fun opening(): OpeningPart {
        val ground = MaterialTheme.colorScheme.background
        return remember(ground) { MaterialOpening(ground) }
    }

    @Composable
    override fun arrival(): ArrivalPart {
        val bar = MaterialTheme.colorScheme.surfaceContainerHighest
        return remember(bar) { MaterialArrival(bar) }
    }

    override val rowNames: Dp = 104.dp

    @Composable
    override fun secondButton(button: MainButton, modifier: Modifier) = mainButton(button, modifier)

    @Composable
    override fun buttonBeside(side: @Composable () -> Unit, button: MainButton, modifier: Modifier) =
        Row(Modifier.padding(horizontal = margin), Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(56.dp).background(secondGround, MaterialTheme.shapes.large), Alignment.Center) { side() }
            MaterialButton(button, modifier.weight(1f))
        }

    override val secondGround: Color
        @Composable get() = secondGroundOf(MaterialTheme.colorScheme)

    @Composable
    override fun rowButton(button: MainButton, modifier: Modifier) =
        MaterialButton(button, modifier.fillMaxWidth(), PaddingValues(horizontal = 8.dp))

    @Composable
    override fun foot(foot: Foot, modifier: Modifier) {
        val ground = if (foot.isBeside) {
            Modifier.footGround()
        } else {
            Modifier.background(MaterialTheme.colorScheme.surfaceContainer)
        }
        Row(
            ground.then(modifier)
                .padding(top = 8.dp, end = if (foot.end == null) margin + foot.endCorner else 0.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val since = rememberSince(foot.start.active, LookMotion.TICK_MS)
            FootAction(
                foot,
                false,
                FOOT_SIDE,
                MaterialTheme.colorScheme.primary,
                MaterialTheme.typography.labelMedium,
                inside = Modifier.graphicsLayer {
                    if (foot.start.active) scaleX = lerp(0.6f, 1f, doneOf(since(), LookMotion.TICK_MS))
                    scaleY = scaleX
                },
            )
            val button = foot.button
            if (button == null) {
                FootText(foot.text, Modifier.weight(1f))
            } else {
                MaterialButton(button, Modifier.weight(1f))
            }
            FootAction(foot, true, FOOT_SIDE, MaterialTheme.colorScheme.primary, MaterialTheme.typography.labelMedium)
        }
    }

    @Composable
    override fun chapterNumber(number: ChapterNumber) = NumberText(number)

    /** In line with the chapters' names. */
    @Composable
    override fun uploadStart(rail: Rail): Dp = margin + numberWidth() + 8.dp

    @Composable
    override fun upload(
        isShown: Boolean,
        rail: Rail,
        x: Dp,
        modifier: Modifier,
        content: @Composable RowScope.() -> Unit,
    ) = Row(
        modifier.heightIn(min = 56.dp).padding(end = margin - 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Under the chapters' numbers; it has 2 round it
        Box(Modifier.width(uploadStart(rail)).padding(start = margin - 2.dp)) {
            RadioButton(selected = isShown, onClick = null)
        }
        content()
    }

    @Composable
    override fun coverage(runs: List<ClosedFloatingPointRange<Float>>, modifier: Modifier) =
        Spacer(modifier.height(4.dp).coverageBar(runs, lookColors.ink, MaterialTheme.colorScheme.outlineVariant, 4.dp))

    @Composable
    override fun pictureEdge(edge: PictureEdge, share: Float, color: Color, side: Dp): Modifier {
        if (edge == PictureEdge.END) return Modifier.clip(RoundedCornerShape(bottomEnd = 16.dp))
        val background = MaterialTheme.colorScheme.background
        return Modifier.drawWithContent {
            drawContent()
            val top = size.height - PictureFade.toPx()
            drawRect(
                Brush.verticalGradient(listOf(background.copy(alpha = 0f), background), startY = top),
                topLeft = Offset(0f, top),
            )
        }
    }

    override fun pictureCut(edge: PictureEdge, width: Dp): Dp = if (edge == PictureEdge.HEADER) PictureFade else 0.dp

    @Composable
    override fun stripMark(place: Density.() -> Rect): Modifier = ring({ 7.dp.toPx() }, place)

    @Composable
    override fun swatchMark(place: Density.() -> Rect): Modifier = ring({ place().height / 2 }, place)

    @Composable
    private fun ring(corner: Density.() -> Float, place: Density.() -> Rect): Modifier {
        val ink = MaterialTheme.colorScheme.onBackground
        return Modifier.drawWithContent {
            drawContent()
            val line = 3.dp.toPx()
            val at = place().deflate(line / 2)
            val left = if (layoutDirection == LayoutDirection.Ltr) at.left else size.width - at.right
            drawRoundRect(ink, Offset(left, at.top), at.size, CornerRadius(corner()), Stroke(line))
        }
    }

    @Composable
    override fun trayEdge(spots: Density.() -> TraySpots): Modifier {
        val ground = MaterialTheme.colorScheme.surfaceContainerHigh
        return Modifier.drawBehind {
            drawRect(ground)
            val tray = spots()
            val at = tray.cover.let { if (layoutDirection == LayoutDirection.Ltr) it else size.width - it }
            val half = trayReach.toPx()
            val tip = Path().apply {
                moveTo(at - half, 0f)
                lineTo(at, -half * tray.share)
                lineTo(at + half, 0f)
                close()
            }
            drawPath(tip, ground)
        }
    }

    override val trayReach: Dp = 6.dp

    @Composable
    override fun trayButton(button: MainButton, modifier: Modifier) = MaterialButton(button, modifier.fillMaxWidth())

    @Composable
    override fun wordStyle(kind: WordKind) = with(MaterialTheme) {
        val isChips = kind != WordKind.PLACES && kind != WordKind.MINOR
        WordStyle(
            text = if (kind == WordKind.MINOR) typography.labelLarge else typography.titleMedium,
            picked = colorScheme.primary,
            other = colorScheme.onSurfaceVariant,
            count = colorScheme.primary,
            beside = 12.dp,
            start = when {
                !isChips -> margin - 12.dp
                kind == WordKind.LISTINGS -> LISTINGS_START
                else -> margin
            },
            foot = WORDS_FOOT,
            gap = 8.dp,
            sideEnd = 12.dp,
            height = when (kind) {
                WordKind.PLACES, WordKind.MINOR -> Dp.Unspecified
                WordKind.FILTERS -> 40.dp
                WordKind.LISTINGS -> 56.dp
                WordKind.SHEET -> 72.dp
            },
            isChips = isChips,
        )
    }

    @Composable
    override fun wordTrack(kind: WordKind, spots: Density.() -> WordSpots): Modifier {
        if (kind == WordKind.LISTINGS) return fadedEnds(MaterialTheme.colorScheme.surface, spots)
        if (kind == WordKind.FILTERS || kind == WordKind.SHEET) return Modifier
        val color = MaterialTheme.colorScheme.primary
        return Modifier.drawBehind {
            val at = spots()
            if (!at.isShown) return@drawBehind
            val left = if (layoutDirection == LayoutDirection.Ltr) at.from else size.width - at.to
            val line = Size(at.to - at.from - 24.dp.toPx(), 3.dp.toPx())
            drawRect(color, Offset(left + 12.dp.toPx(), size.height - WORDS_FOOT.toPx() - line.height), line)
        }
    }

    /** Where the row goes on, its chips fade out into the [ground]. */
    private fun fadedEnds(ground: Color, spots: Density.() -> WordSpots) = Modifier.drawWithContent {
        drawContent()
        val at = spots()
        val start = LISTINGS_START.toPx()
        val width = 24.dp.toPx()
        val area = Size(width, size.height)
        fromStart {
            if (at.first < start) {
                drawRect(Brush.horizontalGradient(listOf(ground, Color.Transparent), 0f, width), size = area)
            }
            if (at.last > at.room - start + 1) {
                val from = at.room - width
                val fade = Brush.horizontalGradient(listOf(Color.Transparent, ground), from, at.room)
                drawRect(fade, Offset(from, 0f), area)
            }
        }
    }

    @Composable
    override fun wordChip(word: LookChip, kind: WordKind) =
        if (kind == WordKind.FILTERS) MaterialChip(word) else MaterialPill(word)

    @Composable
    override fun chip(chip: LookChip) = MaterialChip(chip)

    @Composable
    override fun editedWord(text: AnnotatedString, isOn: Boolean, isOwn: Boolean) =
        MaterialEditedWord(text, isOn, isOwn)

    @Composable
    override fun sheetGroup(isFirst: Boolean): Modifier = Modifier
        .padding(top = if (isFirst) 0.dp else 12.dp)
        .background(lookColors.ink.copy(alpha = 0.07f), MaterialTheme.shapes.large)
        .clip(MaterialTheme.shapes.large)
        .padding(horizontal = 12.dp, vertical = 4.dp)

    @Composable
    override fun seriesLink(label: String, onClick: () -> Unit, modifier: Modifier, leading: @Composable () -> Unit) =
        MaterialSeriesLink(label, onClick, modifier, leading)

    override fun tick() = Tick(Offset(5.4f, 12f), Offset(9.6f, 16.1f), Offset(18.5f, 7.2f), wide = 2f)

    @Composable
    override fun downloadMark(): DownloadMark = downloads.of(lookColors)

    private val downloads = PerColors(::MaterialDownload)

    override val actionStyle: ActionStyle
        @Composable get() {
            val scheme = MaterialTheme.colorScheme
            val ground = if (LocalTabsPlace.current == null) scheme.surfaceContainer else scheme.surfaceContainerHigh
            return ActionStyle(56.dp, top = 8.dp, foot = 8.dp, ground, MaterialTheme.typography.labelSmall)
        }

    @Composable
    override fun actionTrack(count: Int, floats: Boolean): Modifier = if (floats) pill() else Modifier

    /** One bar fades into the other. Under one that floats this is there soon, or the page would show through both. */
    @Composable
    override fun actionsCome(isUnder: () -> Boolean, floats: Boolean, part: () -> Float): Modifier {
        val ground = if (floats) Modifier else Modifier.background(MaterialTheme.colorScheme.surfaceContainer)
        return Modifier
            .graphicsLayer { alpha = if (isUnder()) (part() * 3).coerceAtMost(1f) else part() }
            .then(ground)
    }

    override fun actionsCover(part: () -> Float): Modifier = Modifier.graphicsLayer { alpha = 1 - part() }

    /** What floats over a page's foot. */
    @Composable
    private fun pill() = Modifier.shadow(3.dp, CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh)

    @Composable
    override fun barStyle(metrics: BarMetrics) = BarStyle(
        height = metrics.touch + INSET * 2,
        beside = 48.dp,
        // The secondary colors of some themes are all but gray
        picked = MaterialTheme.colorScheme.onPrimary,
        other = MaterialTheme.colorScheme.onSurfaceVariant,
        press = MarkShape(INSET, metrics.touch),
        maxWidth = 480.dp,
        floats = true,
        hasAccentMark = true,
    )

    @Composable
    override fun barTrack(spots: () -> BarSpots, sunk: () -> Float): Modifier {
        val pill = MaterialTheme.colorScheme.primary
        return pill()
            .drawBehind {
                val at = spots()
                // Held, it swells
                val inset = INSET.toPx() * (1 - 0.75f * at.held)
                val left = if (layoutDirection == LayoutDirection.Ltr) at.from else size.width - at.to
                val pillSize = Size(at.to - at.from - inset * 2, size.height - inset * 2)
                drawRoundRect(pill, Offset(left + inset, inset), pillSize, CornerRadius(pillSize.height / 2))
            }
    }

    @Composable
    override fun sideStyle(): SideStyle {
        val scheme = MaterialTheme.colorScheme
        return SideStyle(
            place = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp, lineHeight = 24.sp),
            view = MaterialTheme.typography.bodyMedium,
            count = MaterialTheme.typography.bodySmall,
            placeColor = scheme.onSurface,
            here = scheme.onSurface,
            viewColor = scheme.onSurfaceVariant,
            marked = scheme.onPrimary,
            markedCount = scheme.onPrimary,
            markedNew = scheme.onPrimary,
        )
    }

    /** The bar's pill, in a tonal panel. */
    @Composable
    override fun sideTrack(spots: Density.() -> SideSpots): Modifier {
        val scheme = MaterialTheme.colorScheme
        return Modifier.drawBehind {
            drawRect(scheme.surfaceContainer)
            val at = spots()
            onSpot(at) { row ->
                val side = 6.dp.toPx()
                val pill = Size(size.width - at.inset - side * 2, row.foot - row.top - side)
                val left = side + if (layoutDirection == LayoutDirection.Ltr) at.inset else 0f
                val round = CornerRadius(minOf(pill.height / 2, 21.dp.toPx()))
                drawRoundRect(scheme.primary, Offset(left, row.top + side / 2), pill, round)
            }
        }
    }

    private val INSET = 8.dp

    private val LISTINGS_START = 8.dp

    /** Under the line of the word shown. */
    private val WORDS_FOOT = 8.dp
}

@Composable
private fun MaterialButton(
    button: MainButton,
    modifier: Modifier,
    padding: PaddingValues = ButtonDefaults.ContentPadding,
) {
    val colors = ButtonDefaults.buttonColors(containerColor = button.container, contentColor = button.content)
    // Material's own can't be held
    Surface(
        modifier = modifier.heightIn(min = 56.dp),
        shape = MaterialTheme.shapes.large,
        color = if (button.enabled) colors.containerColor else colors.disabledContainerColor,
        contentColor = if (button.enabled) colors.contentColor else colors.disabledContentColor,
    ) {
        Box(
            modifier = Modifier
                .combinedClickable(
                    enabled = button.enabled,
                    role = Role.Button,
                    onLongClickLabel = button.hold?.label,
                    onLongClick = button.hold?.run,
                    onClick = button.onClick,
                )
                .padding(padding),
            contentAlignment = Alignment.Center,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                button.leading?.invoke()
                Text(
                    text = button.together,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** What is under the page's own ink: that isn't meant to be read on a container of another colour. */
internal fun secondGroundOf(scheme: ColorScheme): Color =
    scheme.onBackground.copy(alpha = 0.12f).compositeOver(scheme.background)

/** Where a picture's foot turns into the page. */
private val PictureFade = 48.dp
