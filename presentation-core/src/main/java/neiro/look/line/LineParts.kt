package neiro.look.line

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import mihon.icons.custommaterialsymbols.CustomMaterialSymbols
import mihon.icons.custommaterialsymbols.line.Back
import mihon.icons.custommaterialsymbols.line.BookmarkSelected
import mihon.icons.custommaterialsymbols.line.Browse
import mihon.icons.custommaterialsymbols.line.BrowseSelected
import mihon.icons.custommaterialsymbols.line.Download
import mihon.icons.custommaterialsymbols.line.DownloadSelected
import mihon.icons.custommaterialsymbols.line.Favourite
import mihon.icons.custommaterialsymbols.line.Filter
import mihon.icons.custommaterialsymbols.line.FilterSelected
import mihon.icons.custommaterialsymbols.line.History
import mihon.icons.custommaterialsymbols.line.HistorySelected
import mihon.icons.custommaterialsymbols.line.Home
import mihon.icons.custommaterialsymbols.line.HomeSelected
import mihon.icons.custommaterialsymbols.line.Library
import mihon.icons.custommaterialsymbols.line.LibrarySelected
import mihon.icons.custommaterialsymbols.line.More
import mihon.icons.custommaterialsymbols.line.MoreSelected
import mihon.icons.custommaterialsymbols.line.Search
import mihon.icons.custommaterialsymbols.line.Updates
import mihon.icons.custommaterialsymbols.line.UpdatesSelected
import neiro.look.LookEasing
import neiro.look.LookField
import neiro.look.LookIcon
import neiro.look.LookLabel
import neiro.look.LookMark
import neiro.look.LookMotion
import neiro.look.LookParts
import neiro.look.PickMark
import neiro.look.Reveal
import neiro.look.ScrollSpots
import neiro.look.ScrollStyle
import neiro.look.ToastStyle
import neiro.look.asOneLine
import neiro.look.fromStart
import neiro.look.lookColors
import neiro.look.lookMotion
import neiro.look.mirrored
import neiro.look.pickMark
import tachiyomi.presentation.core.R
import tachiyomi.presentation.core.screens.EmptyScreenAction

internal object LineParts : LookParts() {

    @Composable
    override fun switch(
        checked: Boolean,
        onCheckedChange: ((Boolean) -> Unit)?,
        modifier: Modifier,
        enabled: Boolean,
    ): Boolean {
        LineSwitch(checked, onCheckedChange, modifier, enabled)
        return true
    }

    @Composable
    override fun mark(mark: LookMark, onClick: (() -> Unit)?, modifier: Modifier, enabled: Boolean): Boolean {
        LineMark(mark, onClick, modifier, enabled)
        return true
    }

    @Composable
    override fun slider(
        value: Int,
        onValueChange: (Int) -> Unit,
        modifier: Modifier,
        enabled: Boolean,
        range: IntProgression,
        steps: Int,
        onValueChangeFinished: (() -> Unit)?,
        interactionSource: MutableInteractionSource,
    ): Boolean {
        LineSlider(
            value,
            onValueChange,
            modifier,
            enabled,
            range,
            steps,
            onValueChangeFinished,
            interactionSource,
        )
        return true
    }

    @Composable
    override fun tabs(tabs: List<String>, pager: PagerState, onSelect: (Int) -> Unit, modifier: Modifier): Boolean {
        LineTabRow(
            tabs = tabs,
            place = { pager.currentPage + pager.currentPageOffsetFraction },
            selected = pager.currentPage,
            onSelect = onSelect,
            modifier = modifier,
            // In a sheet the words start where its rows do
            margin = 24.dp,
        )
        return true
    }

    @Composable
    override fun header(
        titleContent: @Composable () -> Unit,
        modifier: Modifier,
        backgroundColor: Color?,
        navigateUp: (() -> Unit)?,
        navigationIcon: ImageVector?,
        actions: @Composable RowScope.() -> Unit,
        isActionMode: Boolean,
        onCancelActionMode: () -> Unit,
        scrollBehavior: TopAppBarScrollBehavior?,
    ): Boolean {
        LineHeader(
            titleContent,
            modifier,
            backgroundColor,
            navigateUp,
            navigationIcon,
            actions,
            isActionMode,
            onCancelActionMode,
            scrollBehavior,
        )
        return true
    }

    @Composable
    override fun title(title: String?, subtitle: String?, modifier: Modifier): Boolean {
        LineTitle(title, subtitle, modifier)
        return true
    }

    @Composable
    override fun sheetTop(): Boolean {
        LineSheetTop()
        return true
    }

    @Composable
    override fun menuOpening(from: () -> TransformOrigin): Reveal {
        val shape = MaterialTheme.shapes.large
        return remember(shape, from) { LineUncover(shape, from) }
    }

    @Composable
    override fun dialogOpening(titleFoot: () -> Float): Reveal {
        val color = lookColors.rule
        return remember(color, titleFoot) {
            LineAcross(LookMotion.DRAW_MS, color, spread = 40.dp, peak = 5.dp, stays = false) {
                titleFoot() + 8.dp.toPx()
            }
        }
    }

    override val dialogWindow = R.style.NeiroWindow_FadesIn

    @Composable
    override fun empty(
        message: String,
        actions: List<EmptyScreenAction>?,
        modifier: Modifier,
        content: (@Composable () -> Unit)?,
    ): Boolean {
        LineEmpty(message, actions, modifier, content)
        return true
    }

    @Composable
    override fun loading(modifier: Modifier): Boolean {
        LineLoading(modifier)
        return true
    }

    override val loadingAt = LINE_STATE_AT

    @Composable
    override fun pull(state: PullToRefreshState, refreshing: Boolean, behind: Dp, modifier: Modifier): Boolean {
        LinePull(state, refreshing, behind, modifier)
        return true
    }

    @Composable
    override fun workLine(still: Boolean, modifier: Modifier): Boolean {
        TravellingLine(lookColors.accent, Color.Transparent, modifier.height(6.dp), still)
        return true
    }

    @Composable
    override fun badge(
        text: String?,
        icon: ImageVector?,
        color: Color,
        contentColor: Color,
        modifier: Modifier,
    ): Boolean {
        val colors = lookColors
        // Only what is new or on the device has a colour of its own
        val tint = if (color == MaterialTheme.colorScheme.tertiary) colors.accent else colors.ink
        val inside = modifier.background(colors.bg).heightIn(min = 20.dp).padding(horizontal = 6.dp)
        Box(inside, contentAlignment = Alignment.TopCenter) {
            // An icon stands as high as the numbers beside it
            Text(
                text = text.orEmpty(),
                modifier = Modifier.padding(top = 1.dp).asOneLine(MaterialTheme.typography.labelMedium),
                color = tint,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
            )
            if (icon != null) Icon(icon, null, Modifier.align(Alignment.Center).size(14.dp), tint)
        }
        return true
    }

    @Composable
    override fun badgeShape(): Shape = CircleShape

    @Composable
    override fun pill(text: String, style: TextStyle, modifier: Modifier): Boolean {
        Text(
            text = text,
            modifier = modifier.padding(start = 6.dp),
            color = lookColors.mid,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
        )
        return true
    }

    @Composable
    override fun groupHeading(text: String, modifier: Modifier): Boolean {
        Text(
            text = text,
            modifier = modifier
                .padding(start = LineMargin, end = LineMargin, top = 20.dp, bottom = 8.dp)
                .semantics { heading() },
            color = lookColors.ink,
            style = LineType.group,
        )
        return true
    }

    @Composable
    override fun sheetHeading(text: String): Boolean {
        Text(
            text = text,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 32.dp)
                .padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 4.dp)
                .semantics { heading() },
            color = lookColors.mid,
            style = MaterialTheme.typography.labelMedium,
        )
        return true
    }

    @Composable
    override fun coverShape(): Shape = LineCoverShape

    @Composable
    override fun selected(): Modifier {
        val accent = lookColors.accent
        return Modifier.drawBehind {
            drawRect(accent, alpha = 0.10f)
            fromStart { drawRect(accent, size = Size(5.dp.toPx(), size.height)) }
        }
    }

    /** The bar grows both ways from the middle, over its ground. */
    @Composable
    override fun pickedRow(): PickMark {
        val accent = lookColors.accent
        return remember(accent) {
            pickMark(LookMotion.UNCOVER_MS) { seen, drawn ->
                drawRect(accent, alpha = 0.10f * seen)
                val high = size.height * drawn
                fromStart {
                    drawRect(accent, Offset(0f, (size.height - high) / 2), Size(5.dp.toPx(), high), alpha = seen)
                }
            }
        }
    }

    @Composable
    override fun choice(
        selected: Boolean,
        onClick: () -> Unit,
        label: @Composable () -> Unit,
        modifier: Modifier,
        enabled: Boolean,
        icon: (@Composable () -> Unit)?,
    ): Boolean {
        LineChoice(selected, onClick, label, modifier, enabled, icon)
        return true
    }

    @Composable
    override fun segments(labels: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier): Boolean {
        val place by animateFloatAsState(
            targetValue = selected.coerceAtLeast(0).toFloat(),
            animationSpec = lookMotion.slide(),
            label = "segment",
        )
        LineTabRow(
            tabs = labels,
            place = { place },
            selected = selected,
            onSelect = onSelect,
            // The first word starts at the edge
            modifier = modifier.outset(WordGap / 2),
            margin = WordGap / 2,
        )
        return true
    }

    @Composable
    override fun card(modifier: Modifier, content: @Composable ColumnScope.() -> Unit): Boolean {
        LineCard(modifier, content)
        return true
    }

    @Composable
    override fun cardItem(modifier: Modifier, content: @Composable ColumnScope.() -> Unit): Boolean {
        LineCardItem(modifier, content)
        return true
    }

    @Composable
    override fun section(title: String?, content: @Composable ColumnScope.() -> Unit): Boolean {
        LineSection(title, content)
        return true
    }

    @Composable
    override fun tag(text: String, color: Color, modifier: Modifier): Boolean {
        LineTag(text, color, modifier)
        return true
    }

    @Composable
    override fun progress(progress: () -> Float, modifier: Modifier, isStill: Boolean): Boolean {
        val colors = lookColors
        val still = Modifier.semantics { progressBarRangeInfo = ProgressBarRangeInfo(progress(), 0f..1f) }
        Spacer(
            modifier.then(still).fillMaxWidth().heightIn(min = 8.dp).drawBehind {
                fromStart { way(progress(), center.y, if (isStill) colors.mid else colors.accent, colors.rule, 4.5.dp) }
            },
        )
        return true
    }

    @Composable
    override fun toast(hasAction: Boolean): ToastStyle {
        val shape = remember { RoundedCornerShape(24.dp) }
        val colors = lookColors
        return ToastStyle(
            whole = Modifier.clip(shape).background(colors.panel),
            opening = remember(colors.mid) { LineRound(shape, colors.mid) { TransformOrigin(0.5f, 1f) } },
        )
    }

    @Composable
    override fun floatingButton(
        text: @Composable () -> Unit,
        icon: @Composable () -> Unit,
        onClick: () -> Unit,
        modifier: Modifier,
        expanded: Boolean,
    ): Boolean {
        LineFloatingButton(text, icon, onClick, modifier, expanded)
        return true
    }

    @Composable
    override fun field(focused: Boolean): LookField = lineField(focused)

    @Composable
    override fun labelled(label: LookLabel, modifier: Modifier, content: @Composable () -> Unit) =
        LineLabelled(label, modifier, content)

    override val labelledGap: Dp = 15.dp

    override val margin: Dp = LineMargin

    @Composable
    override fun divider(modifier: Modifier): Boolean {
        Spacer(modifier.height(12.dp))
        return true
    }

    @Composable
    override fun listHeading(): TextStyle = LineType.group.copy(color = lookColors.ink)

    @Composable
    override fun rowIcon(): Color = lookColors.ink

    @Composable
    override fun scrollStyle(label: String) = ScrollStyle(
        text = MaterialTheme.typography.titleMedium,
        color = lookColors.bg,
        padding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
    )

    @Composable
    override fun scrollTrack(spots: () -> ScrollSpots): Modifier = lineScrollTrack(spots)

    @Composable
    override fun scrollLabel(gap: () -> Float): Modifier = lineScrollLabel(gap)

    @Composable
    override fun icon(icon: LookIcon, selected: Boolean): ImageVector = with(CustomMaterialSymbols.Line) {
        when (icon) {
            LookIcon.HOME -> if (selected) HomeSelected else Home
            LookIcon.LIBRARY -> if (selected) LibrarySelected else Library
            LookIcon.UPDATES -> if (selected) UpdatesSelected else Updates
            LookIcon.HISTORY -> if (selected) HistorySelected else History
            LookIcon.BROWSE -> if (selected) BrowseSelected else Browse
            LookIcon.MORE -> if (selected) MoreSelected else More
            LookIcon.SEARCH -> Search
            LookIcon.FILTER -> if (selected) FilterSelected else Filter
            LookIcon.DOWNLOAD -> if (selected) DownloadSelected else Download
            LookIcon.BOOKMARK -> BookmarkSelected
            LookIcon.FAVOURITE -> Favourite
            LookIcon.BACK -> MirroredBack
        }
    }
}

private val MirroredBack: ImageVector by lazy { CustomMaterialSymbols.Line.Back.mirrored() }

/** Round corners, less on small covers. */
val LineCoverShape = object : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val radius = with(density) { if (size.width < 64.dp.toPx()) 6.dp.toPx() else 10.dp.toPx() }
        return Outline.Rounded(RoundRect(size.toRect(), CornerRadius(radius)))
    }
}
