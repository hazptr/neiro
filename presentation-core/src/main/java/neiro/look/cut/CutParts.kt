package neiro.look.cut

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import mihon.icons.custommaterialsymbols.CustomMaterialSymbols
import mihon.icons.custommaterialsymbols.cut.Back
import mihon.icons.custommaterialsymbols.cut.Bookmark
import mihon.icons.custommaterialsymbols.cut.Browse
import mihon.icons.custommaterialsymbols.cut.Download
import mihon.icons.custommaterialsymbols.cut.FavouriteOff
import mihon.icons.custommaterialsymbols.cut.Filter
import mihon.icons.custommaterialsymbols.cut.History
import mihon.icons.custommaterialsymbols.cut.Home
import mihon.icons.custommaterialsymbols.cut.Library
import mihon.icons.custommaterialsymbols.cut.More
import mihon.icons.custommaterialsymbols.cut.Search
import mihon.icons.custommaterialsymbols.cut.Updates
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Close
import neiro.look.LoadingSign
import neiro.look.LookField
import neiro.look.LookIcon
import neiro.look.LookLabel
import neiro.look.LookMark
import neiro.look.LookMotion
import neiro.look.LookParts
import neiro.look.MovingLine
import neiro.look.OverField
import neiro.look.PickMark
import neiro.look.Reveal
import neiro.look.ScrollSpots
import neiro.look.ScrollStyle
import neiro.look.ToastStyle
import neiro.look.asOneLine
import neiro.look.fromStart
import neiro.look.lookColors
import neiro.look.mirrored
import neiro.look.saidOver
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.R
import tachiyomi.presentation.core.components.material.DISABLED_ALPHA
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreenAction
import kotlin.math.roundToInt

internal object CutParts : LookParts() {

    @Composable
    override fun switch(
        checked: Boolean,
        onCheckedChange: ((Boolean) -> Unit)?,
        modifier: Modifier,
        enabled: Boolean,
    ): Boolean {
        val touch = if (onCheckedChange != null) {
            Modifier
                .minimumInteractiveComponentSize()
                .toggleable(checked, null, null, enabled, Role.Switch, onCheckedChange)
        } else {
            Modifier
        }
        SwitchPanels(checked, enabled, modifier.then(touch))
        return true
    }

    @Composable
    override fun mark(mark: LookMark, onClick: (() -> Unit)?, modifier: Modifier, enabled: Boolean): Boolean {
        val touch = when {
            onClick == null -> Modifier

            mark.isChoice ->
                Modifier
                    .minimumInteractiveComponentSize()
                    .selectable(mark.isOn, null, null, enabled, Role.RadioButton, onClick)

            else ->
                Modifier
                    .minimumInteractiveComponentSize()
                    .toggleable(mark.isOn, null, null, enabled, Role.Checkbox) { onClick() }
        }
        MarkPanel(mark, enabled, modifier.then(touch))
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
        val colors = lookColors
        val first = range.first.toFloat()
        val last = range.last.toFloat()
        val state = key(steps, range) {
            rememberSliderState(value = value.toFloat(), steps = steps, trackRange = first..last)
        }
        state.value = value.toFloat()
        Slider(
            state = state,
            modifier = modifier.alpha(if (enabled) 1f else DISABLED_ALPHA),
            enabled = enabled,
            onValueChange = { onValueChange(it.roundToInt()) },
            onValueChangeFinished = onValueChangeFinished,
            interactionSource = interactionSource,
            thumb = { Spacer(Modifier.size(THUMB + leanOf(THUMB_HEIGHT), THUMB_HEIGHT).panel(colors.accent)) },
            track = {
                Spacer(
                    Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .sliderTrack({
                            if (last >
                                first
                            ) {
                                (it.value - first) / (last - first)
                            } else {
                                0f
                            }
                        }, colors.accent, colors.tone),
                )
            },
        )
        return true
    }

    /** The two parts of the bar with the thumb's room between them. */
    private fun Modifier.sliderTrack(part: () -> Float, done: Color, rest: Color) = drawWithCache {
        val lean = leanPx(size.height)
        val room = (THUMB / 2 + Gutter).toPx()
        val before = Path()
        val after = Path()
        onDrawBehind {
            val at = part() * size.width
            before.rewind()
            if (at - room > lean) {
                before.panel(0f, 0f, at - room + lean / 2, size.height, lean, start = false)
            }
            after.rewind()
            if (size.width - at - room > lean) {
                after.panel(at + room - lean / 2, 0f, size.width, size.height, lean, end = false)
            }
            fromStart {
                drawPath(before, done)
                drawPath(after, rest)
            }
        }
    }

    @Composable
    override fun tabs(tabs: List<String>, pager: PagerState, onSelect: (Int) -> Unit, modifier: Modifier): Boolean {
        val selected = pager.targetPage.coerceIn(0, tabs.lastIndex.coerceAtLeast(0))
        CutStrip(tabs, selected, onSelect, modifier.padding(horizontal = PageMargin, vertical = 4.dp))
        return true
    }

    /**
     * The title, large on the pages without a way back, where it shrinks into the page as the list scrolls. A see-through
     * [backgroundColor] is a header over a picture: its buttons then lie on panels of the page.
     */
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
        val colors = lookColors
        val solid = backgroundColor?.alpha ?: 1f
        val hasBack = navigateUp != null || isActionMode
        val large = !hasBack && solid == 1f
        val fill = if (isActionMode) colors.panel else colors.bg
        val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
        Box(
            modifier
                .fillMaxWidth()
                // Taps on it stay with it
                .pointerInput(Unit) {}
                .drawBehind {
                    val shrunk = if (large) shrunk(scrollBehavior, SHRINK.toPx()) else 0f
                    drawRect(fill.copy(alpha = solid), size = size.copy(height = size.height - shrunk))
                },
        ) {
            Row(
                modifier = Modifier
                    .windowInsetsPadding(TopAppBarDefaults.windowInsets)
                    .graphicsLayer {
                        translationY = if (large) -shrunk(scrollBehavior, SHRINK.toPx()) / 2 else 0f
                    }
                    .heightIn(
                        min = if (large) {
                            LARGE_HEADER
                        } else if (isActionMode) {
                            ACTION_HEADER
                        } else {
                            HEADER
                        },
                    )
                    .fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CompositionLocalProvider(
                    LocalContentColor provides colors.ink,
                    LocalTextStyle provides CutType.series.sized(28.sp),
                    LocalLargeTitle provides large,
                ) {
                    if (hasBack) {
                        Box(
                            Modifier
                                .background(colors.bg.copy(alpha = 1f - solid))
                                .padding(start = 4.dp, end = if (solid < 1f) 4.dp else 0.dp),
                        ) {
                            BackButton(navigateUp, navigationIcon, isActionMode, onCancelActionMode)
                        }
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = if (hasBack) 4.dp else PageMargin, end = 8.dp)
                            .graphicsLayer {
                                if (!large) return@graphicsLayer
                                val share = shrunk(scrollBehavior, SHRINK.toPx()) / SHRINK.toPx()
                                scaleX = 1f - (1f - SMALL_TITLE) * share
                                scaleY = scaleX
                                transformOrigin = TransformOrigin(
                                    if (rtl) 1f else 0f,
                                    0.5f,
                                )
                            },
                    ) { titleContent() }
                    Row(
                        modifier = Modifier
                            .background(colors.bg.copy(alpha = 1f - solid))
                            .padding(start = if (solid < 1f) 4.dp else 0.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        content = actions,
                    )
                }
            }
        }
        return true
    }

    @Composable
    private fun BackButton(
        navigateUp: (() -> Unit)?,
        navigationIcon: ImageVector?,
        isActionMode: Boolean,
        onCancelActionMode: () -> Unit,
    ) {
        if (isActionMode) {
            IconButton(onClick = onCancelActionMode) {
                Icon(MaterialSymbols.Rounded.Close, contentDescription = stringResource(MR.strings.action_cancel))
            }
        } else if (navigateUp != null) {
            IconButton(onClick = navigateUp) {
                Icon(
                    navigationIcon ?: MirroredBack,
                    contentDescription = stringResource(MR.strings.action_bar_up_description),
                )
            }
        }
    }

    /** How much of [most] a header has given up to the list scrolled under it. */
    private fun shrunk(behavior: TopAppBarScrollBehavior?, most: Float): Float =
        (-(behavior?.state?.contentOffset ?: 0f)).coerceIn(0f, most)

    @Composable
    override fun title(title: String?, subtitle: String?, modifier: Modifier): Boolean {
        val large = LocalLargeTitle.current
        val style = if (large) CutType.screen else CutType.series.sized(if (subtitle == null) 28.sp else 24.sp)
        Column(modifier) {
            title?.let {
                Text(
                    text = it,
                    modifier = Modifier.semantics { heading() },
                    style = style.fitted(it),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            subtitle?.let { MovingLine(it, CutType.small, lookColors.mid) }
        }
        return true
    }

    @Composable
    override fun sheetTop(): Boolean {
        val colors = lookColors
        // Pulled all the way up the sheet goes on behind the status bar, with nothing to be set apart from
        val top = WindowInsets.safeDrawing.getTop(LocalDensity.current)
        var isFull by remember { mutableStateOf(false) }
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(
                Modifier
                    .fillMaxWidth()
                    .height(Gutter)
                    .onGloballyPositioned { isFull = it.positionInWindow().y <= top }
                    .drawBehind { if (!isFull) drawRect(colors.bg) },
            )
            Spacer(Modifier.padding(vertical = 10.dp).size(44.dp, 6.dp).panel(colors.ink.copy(alpha = 0.38f)))
        }
        return true
    }

    @Composable
    override fun menuOpening(from: () -> TransformOrigin): Reveal =
        remember(from) { CutApart(LookMotion.UNCOVER_MS) { from().pivotFractionX } }

    @Composable
    override fun dialogOpening(titleFoot: () -> Float): Reveal = remember { CutApart(LookMotion.DRAW_MS) { 0.5f } }

    override val dialogWindow = R.style.NeiroWindow

    @Composable
    override fun empty(
        message: String,
        actions: List<EmptyScreenAction>?,
        modifier: Modifier,
        content: (@Composable () -> Unit)?,
    ): Boolean {
        val colors = lookColors
        BoxWithConstraints(modifier) {
            // Over a keyboard the words matter more than the picture
            val hasRoom = if (content == null) maxHeight > 320.dp else maxHeight >= 420.dp
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                if (hasRoom) Spacer(Modifier.size(112.dp, 160.dp).emptyPage(colors.rule))
                Text(
                    text = message,
                    modifier = Modifier.saidOver(
                        content,
                    ).padding(top = if (hasRoom) 20.dp else 0.dp).widthIn(max = 420.dp),
                    color = colors.ink,
                    style = CutType.body,
                    textAlign = TextAlign.Center,
                )
                content?.let { Box(Modifier.padding(top = 20.dp)) { it() } }
                if (!actions.isNullOrEmpty()) {
                    Row(
                        modifier = Modifier.padding(top = 20.dp),
                        horizontalArrangement = gutterOf(48.dp),
                    ) {
                        actions.forEachIndexed { index, action ->
                            CutButton(
                                label = stringResource(action.stringRes),
                                onClick = action.onClick,
                                // The last has what the others leave
                                modifier = if (index < actions.lastIndex) Modifier else Modifier.weight(1f, false),
                                icon = action.icon,
                                start = index > 0,
                                end = index < actions.lastIndex,
                            )
                        }
                    }
                }
            }
        }
        return true
    }

    @Composable
    override fun loading(modifier: Modifier): Boolean {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingSign() }
        return true
    }

    @Composable
    override fun pull(state: PullToRefreshState, refreshing: Boolean, behind: Dp, modifier: Modifier): Boolean {
        val shown by remember(state, refreshing) { derivedStateOf { refreshing || state.distanceFraction > 0f } }
        if (!shown) return true
        val colors = lookColors
        Box(
            modifier = modifier
                .graphicsLayer {
                    // Comes out from under the header with the finger, and stops where it will refresh
                    val at = if (refreshing) 1f else state.distanceFraction.coerceIn(0f, 1f)
                    translationY = (at - 1f) * (size.height + 12.dp.toPx())
                    alpha = (at * 3).coerceAtMost(1f)
                }
                .padding(top = 12.dp)
                .panel(colors.ink)
                .padding(horizontal = 18.dp, vertical = 8.dp),
        ) {
            val rest = colors.bg.copy(alpha = 0.28f)
            val size = Modifier.size(40.dp, 24.dp)
            if (refreshing) {
                WorkingPanels(colors.bg, rest, size.progressSemantics())
            } else {
                ThreePanels({ state.distanceFraction * 3 }, colors.bg, rest, size)
            }
        }
        return true
    }

    @Composable
    override fun workLine(still: Boolean, modifier: Modifier): Boolean {
        val colors = lookColors
        val line = modifier.height(4.dp).progressSemantics()
        if (still) Spacer(line.background(colors.ink)) else WorkingPanels(colors.ink, colors.tone, line)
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
        Box(
            modifier = modifier
                .background(color)
                .heightIn(min = 20.dp)
                .padding(horizontal = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            // An icon stands as high as the numbers beside it
            Text(text.orEmpty(), Modifier.asOneLine(CutType.label), contentColor, style = CutType.label, maxLines = 1)
            if (icon != null) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(14.dp), tint = contentColor)
            }
        }
        return true
    }

    @Composable
    override fun badgeShape(): Shape = EndPanel

    @Composable
    override fun pill(text: String, style: TextStyle, modifier: Modifier): Boolean {
        val colors = lookColors
        Box(
            modifier = modifier
                .padding(start = 4.dp)
                .panel(colors.tone)
                .padding(horizontal = 10.dp, vertical = 2.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(text, color = colors.ink, style = style, maxLines = 1)
        }
        return true
    }

    @Composable
    override fun groupHeading(text: String, modifier: Modifier): Boolean {
        Heading(text, modifier.padding(start = PageMargin, end = PageMargin, top = 20.dp, bottom = 4.dp))
        return true
    }

    @Composable
    override fun sheetHeading(text: String): Boolean {
        Heading(text, Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 4.dp), 20)
        return true
    }

    @Composable
    override fun coverShape(): Shape = CoverCorners

    @Composable
    override fun sheetShape(): Shape = CoverCorners

    @Composable
    override fun selected(): Modifier {
        val tone = lookColors.tone
        // Leans into the margin only, or a tall row's text would run out of it
        return Modifier.panel(start = false, maxLean = 16.dp) { tone }
    }

    /** Cut out from the start, and back again. */
    @Composable
    override fun pickedRow(): PickMark {
        val tone = lookColors.tone
        return remember(tone) { cutPickedRow(tone) }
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
        CutChoice(selected, onClick, modifier, enabled) {
            icon?.invoke()
            label()
        }
        return true
    }

    @Composable
    override fun segments(labels: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier): Boolean {
        CutStrip(labels, selected, onSelect, modifier, Role.RadioButton)
        return true
    }

    @Composable
    override fun card(modifier: Modifier, content: @Composable ColumnScope.() -> Unit): Boolean {
        Column(
            modifier = modifier
                .clip(CoverCorners)
                .background(lookColors.tone)
                .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            content = content,
        )
        return true
    }

    @Composable
    override fun cardItem(modifier: Modifier, content: @Composable ColumnScope.() -> Unit): Boolean {
        val colors = lookColors
        // Solid under its tone: one being moved lies over others
        Column(modifier.clip(CoverCorners).background(colors.bg).background(colors.tone), content = content)
        return true
    }

    @Composable
    override fun section(title: String?, content: @Composable ColumnScope.() -> Unit): Boolean {
        if (title != null) Heading(title, Modifier.padding(start = PageMargin, end = PageMargin, top = 12.dp), 20)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = PageMargin, vertical = 8.dp)
                .clip(CoverCorners)
                .background(lookColors.tone)
                .padding(vertical = 14.dp, horizontal = 8.dp),
            content = content,
        )
        return true
    }

    @Composable
    override fun tag(text: String, color: Color, modifier: Modifier): Boolean {
        Text(
            text = text,
            modifier = modifier
                .clip(CoverCorners)
                .background(color.copy(alpha = 0.14f))
                .padding(horizontal = 5.dp, vertical = 1.dp),
            color = color,
            style = CutType.label.sized(12.sp),
            maxLines = 1,
        )
        return true
    }

    @Composable
    override fun progress(progress: () -> Float, modifier: Modifier, isStill: Boolean): Boolean {
        val colors = lookColors
        Spacer(
            modifier
                .fillMaxWidth()
                .height(6.dp)
                .semantics { progressBarRangeInfo = ProgressBarRangeInfo(progress(), 0f..1f) }
                .splitBar({ progress().coerceIn(0f, 1f) }, if (isStill) colors.mid else colors.ink, colors.tone),
        )
        return true
    }

    @Composable
    override fun toast(hasAction: Boolean): ToastStyle {
        val colors = lookColors
        // A rim, so it stands out from the panels under it
        val rim = Modifier.drawBehind {
            val out = Gutter.toPx()
            drawRect(colors.bg, Offset(-out, -out), Size(size.width + out * 2, size.height + out * 2))
        }
        val rise = remember { CutRise(CutStyle.motion.sheetMs) }
        if (!hasAction) return ToastStyle(rim.background(colors.panel), rise)
        return ToastStyle(
            whole = rim,
            opening = rise,
            message = Modifier.background(colors.panel, SplitShape(isEnd = false)),
            action = Modifier.clip(SplitShape(isEnd = true)).background(colors.panel),
            actionWidth = 88.dp,
        )
    }

    override fun toastLeaving(gone: () -> Float): Modifier = Modifier.drawWithContent { sunk(gone()) }.graphicsLayer {}

    @Composable
    override fun floatingButton(
        text: @Composable () -> Unit,
        icon: @Composable () -> Unit,
        onClick: () -> Unit,
        modifier: Modifier,
        expanded: Boolean,
    ): Boolean {
        val colors = lookColors
        Row(
            modifier = modifier
                // A rim, so it stands out from the rows under it
                .panel(colors.bg)
                .padding(3.dp)
                .clip(FloatingPanel)
                .background(colors.ink)
                .clickable(role = Role.Button, onClick = onClick)
                .heightIn(min = 50.dp)
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CompositionLocalProvider(
                LocalContentColor provides colors.bg,
                LocalTextStyle provides CutType.rowSmall,
            ) {
                icon()
                if (expanded) text()
            }
        }
        return true
    }

    @Composable
    override fun field(focused: Boolean): LookField {
        val colors = lookColors
        val line = if (focused) colors.ink else colors.ink.copy(alpha = 0f)
        return LookField(
            container = colors.panel,
            shape = CoverCorners,
            margin = PageMargin,
            modifier = Modifier.drawWithContent {
                drawContent()
                val high = 2.dp.toPx()
                drawRect(line, topLeft = Offset(0f, size.height - high), size = size.copy(height = high))
            },
        )
    }

    @Composable
    override fun labelled(label: LookLabel, modifier: Modifier, content: @Composable () -> Unit) {
        val line = when {
            !label.isLive -> Color.Transparent
            label.color == lookColors.accent -> lookColors.ink
            else -> label.color
        }
        OverField({ label.Draw(MaterialTheme.typography.bodyMedium, Modifier.padding(bottom = 4.dp)) }, modifier) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .drawBehind {
                        drawRect(line, topLeft = Offset(0f, size.height), size = size.copy(height = 2.dp.toPx()))
                    }
                    .background(lookColors.bg, CoverCorners)
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                content()
            }
        }
    }

    override val labelledGap: Dp = 15.dp

    @Composable
    override fun divider(modifier: Modifier): Boolean {
        Spacer(modifier.fillMaxWidth().padding(vertical = 6.dp).height(2.dp).background(lookColors.tone))
        return true
    }

    @Composable
    override fun listHeading(): TextStyle = CutType.heading.sized(20.sp).copy(color = lookColors.ink)

    @Composable
    override fun rowIcon(): Color = lookColors.ink

    @Composable
    override fun scrollStyle(label: String) = ScrollStyle(
        text = CutType.heading.fitted(label),
        color = lookColors.bg,
        padding = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
    )

    @Composable
    override fun scrollTrack(spots: () -> ScrollSpots): Modifier = cutScrollTrack(spots)

    @Composable
    override fun scrollLabel(gap: () -> Float): Modifier = cutScrollLabel()

    @Composable
    override fun icon(icon: LookIcon, selected: Boolean): ImageVector = with(CustomMaterialSymbols.Cut) {
        when (icon) {
            LookIcon.HOME -> Home
            LookIcon.LIBRARY -> Library
            LookIcon.UPDATES -> Updates
            LookIcon.HISTORY -> History
            LookIcon.BROWSE -> Browse
            LookIcon.MORE -> More
            LookIcon.SEARCH -> Search
            LookIcon.FILTER -> Filter
            LookIcon.DOWNLOAD -> Download
            LookIcon.BOOKMARK -> Bookmark
            LookIcon.FAVOURITE -> FavouriteOff
            LookIcon.BACK -> MirroredBack
        }
    }
}

private val MirroredBack: ImageVector by lazy { CustomMaterialSymbols.Cut.Back.mirrored() }

/** A heading between groups. */
@Composable
fun Heading(text: String, modifier: Modifier = Modifier, size: Int = 24) {
    Text(
        text = text,
        modifier = modifier.semantics { heading() },
        color = lookColors.ink,
        style = CutType.heading.sized(size.sp).fitted(text),
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

/** The corners of covers, and of what has the page's own straight edges. */
val CoverCorners: Shape = RoundedCornerShape(2.dp)

/** Straight at the start, leaning at the end. */
private val EndPanel = PanelShape(start = false)

private val FloatingPanel = PanelShape()

private val LocalLargeTitle = compositionLocalOf { false }

/** The heights of headers: on pages with a way back, and on the tabs, which give [SHRINK] up as the list scrolls. */
private val HEADER = 60.dp

/** As high as the library's search and title rows, so its covers stay where they are. */
private val ACTION_HEADER = 64.dp
private val LARGE_HEADER = 72.dp
private val SHRINK: Dp = 16.dp
private const val SMALL_TITLE = 0.65f
private val THUMB = 14.dp
private val THUMB_HEIGHT = 28.dp
