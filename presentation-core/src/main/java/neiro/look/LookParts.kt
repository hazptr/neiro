package neiro.look

import androidx.annotation.StyleRes
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import tachiyomi.core.common.preference.TriState
import tachiyomi.presentation.core.components.material.DISABLED_ALPHA
import tachiyomi.presentation.core.screens.EmptyScreenAction

/**
 * The parts shared by all screens. Each function draws its part and returns true, or draws nothing and returns false,
 * and the caller goes on with its own. A look overrides the ones it draws.
 */
abstract class LookParts {

    /** A switch; a null [onCheckedChange] leaves touch and semantics to the row it is in. */
    @Composable
    open fun switch(
        checked: Boolean,
        onCheckedChange: ((Boolean) -> Unit)?,
        modifier: Modifier,
        enabled: Boolean,
    ): Boolean = false

    /** A tick box's or a choice's mark; a null [onClick] leaves touch and semantics to the row it is in. */
    @Composable
    open fun mark(mark: LookMark, onClick: (() -> Unit)?, modifier: Modifier, enabled: Boolean): Boolean = false

    /** A slider over the whole numbers of [range]. */
    @Composable
    open fun slider(
        value: Int,
        onValueChange: (Int) -> Unit,
        modifier: Modifier,
        enabled: Boolean,
        range: IntProgression,
        steps: Int,
        onValueChangeFinished: (() -> Unit)?,
        interactionSource: MutableInteractionSource,
    ): Boolean = false

    /** The tabs of [pager]'s pages, a few that share the width. */
    @Composable
    open fun tabs(tabs: List<String>, pager: PagerState, onSelect: (Int) -> Unit, modifier: Modifier): Boolean = false

    /** The bar at the top of a page; a plain title in [titleContent] comes through [title]. */
    @Composable
    open fun header(
        titleContent: @Composable () -> Unit,
        modifier: Modifier,
        backgroundColor: Color?,
        navigateUp: (() -> Unit)?,
        navigationIcon: ImageVector?,
        actions: @Composable RowScope.() -> Unit,
        isActionMode: Boolean,
        onCancelActionMode: () -> Unit,
        scrollBehavior: TopAppBarScrollBehavior?,
    ): Boolean = false

    /** A header's plain title. Material's is Mihon's, but for a [subtitle] that goes the other way than the layout. */
    @Composable
    open fun title(title: String?, subtitle: String?, modifier: Modifier): Boolean {
        if (subtitle == null || !isTurned(subtitle)) return false
        Column(modifier) {
            title?.let { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            MovingLine(subtitle, MaterialTheme.typography.bodyMedium)
        }
        return true
    }

    /** The top of a bottom sheet, above its content. */
    @Composable
    open fun sheetTop(): Boolean = false

    /** How a menu opens [from] a place in it, read while drawing; null for Material's way. */
    @Composable
    open fun menuOpening(from: () -> TransformOrigin): Reveal? = null

    /** How a dialog opens, whose title ends at [titleFoot], NaN without one; null for Android's way. */
    @Composable
    open fun dialogOpening(titleFoot: () -> Float): Reveal? = null

    /** What moves a dialog's window, null for Android's. */
    @get:StyleRes
    open val dialogWindow: Int? = null

    @Composable
    open fun empty(
        message: String,
        actions: List<EmptyScreenAction>?,
        modifier: Modifier,
        content: (@Composable () -> Unit)?,
    ): Boolean = false

    /** The whole page is loading. */
    @Composable
    open fun loading(modifier: Modifier): Boolean = false

    /** How far down the page [loading] draws its sign. */
    open val loadingAt: Float = 0.5f

    /** What follows a pull to refresh; [modifier] puts it at the top centre of what's pulled, whose top is [behind]
     * the clock. */
    @Composable
    open fun pull(state: PullToRefreshState, refreshing: Boolean, behind: Dp, modifier: Modifier): Boolean = false

    /** A line for work of unknown length; [still]: animations are off. */
    @Composable
    open fun workLine(still: Boolean, modifier: Modifier): Boolean = false

    /** A label on a cover, a word or an icon; the row of them is clipped to [badgeShape]. */
    @Composable
    open fun badge(text: String?, icon: ImageVector?, color: Color, contentColor: Color, modifier: Modifier): Boolean =
        false

    /** The shape of a cover's row of labels, null for the theme's. */
    @Composable
    open fun badgeShape(): Shape? = null

    /** A small count or value next to a name. */
    @Composable
    open fun pill(text: String, style: TextStyle, modifier: Modifier): Boolean = false

    /** A heading between a list's groups. */
    @Composable
    open fun groupHeading(text: String, modifier: Modifier): Boolean = false

    /** A heading in a sheet. */
    @Composable
    open fun sheetHeading(text: String): Boolean = false

    /** A cover's shape, null for the theme's. */
    @Composable
    open fun coverShape(): Shape? = null

    /** A selected row's background, null for the theme's. */
    @Composable
    open fun selected(): Modifier? = null

    /** How a list's row that can be picked shows it is. */
    @Composable
    open fun pickedRow(): PickMark = materialPickedRow()

    /** The shape of the app's own sheets, which come up from the foot of the screen; null for their round corners. */
    @Composable
    open fun sheetShape(): Shape? = null

    /** One of several choices, or something to turn on; [icon] shows before [label]. */
    @Composable
    open fun choice(
        selected: Boolean,
        onClick: () -> Unit,
        label: @Composable () -> Unit,
        modifier: Modifier,
        enabled: Boolean,
        icon: (@Composable () -> Unit)?,
    ): Boolean = false

    /** A few choices side by side, one of them picked. */
    @Composable
    open fun segments(labels: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier): Boolean = false

    /** A notice the app puts in a box of its own. */
    @Composable
    open fun card(modifier: Modifier, content: @Composable ColumnScope.() -> Unit): Boolean = false

    /** An item of a list the app puts in a box of its own, 16 from the page's sides; one being moved covers others. */
    @Composable
    open fun cardItem(modifier: Modifier, content: @Composable ColumnScope.() -> Unit): Boolean = false

    /** A part of a page under its [title]. */
    @Composable
    open fun section(title: String?, content: @Composable ColumnScope.() -> Unit): Boolean = false

    /** A word that marks a row, in the [color] of what it says: a language's code, "18+". */
    @Composable
    open fun tag(text: String, color: Color, modifier: Modifier): Boolean = false

    /** How far some work is, 0 to 1; one that [isStill] isn't going on now. */
    @Composable
    open fun progress(progress: () -> Float, modifier: Modifier, isStill: Boolean): Boolean = false

    /** What a message for a while stands on, [hasAction] with something to do about it beside it. */
    @Composable
    open fun toast(hasAction: Boolean): ToastStyle {
        val shape = RoundedCornerShape(16.dp)
        return ToastStyle(
            // A sheet it lies over has the panel's colour
            whole = Modifier.shadow(
                3.dp,
                shape,
            ).background(MaterialTheme.colorScheme.inverseSurface, shape).clip(shape),
            opening = remember { FadeIn(LookMotion.UNCOVER_MS) },
            ink = MaterialTheme.colorScheme.inverseOnSurface,
            accent = MaterialTheme.colorScheme.inversePrimary,
        )
    }

    /** Goes round a message as it leaves: [gone] goes from 0 to 1, read while drawing. */
    open fun toastLeaving(gone: () -> Float): Modifier = Modifier.graphicsLayer { alpha = 1f - gone() }

    /** The button floating over a list. */
    @Composable
    open fun floatingButton(
        text: @Composable () -> Unit,
        icon: @Composable () -> Unit,
        onClick: () -> Unit,
        modifier: Modifier,
        expanded: Boolean,
    ): Boolean = false

    /** How the search field at the top of a page is drawn, null for the app's. */
    @Composable
    open fun field(focused: Boolean): LookField? = null

    /** One of a form's fields: [label] and what stands in it. */
    @Composable
    open fun labelled(label: LookLabel, modifier: Modifier, content: @Composable () -> Unit) =
        MaterialLabelled(label, modifier, content)

    /** Between two of them. */
    open val labelledGap: Dp = 9.dp

    /** The space at the sides of a page, null for the app's. */
    open val margin: Dp? = null

    /** A line between two parts of a page. */
    @Composable
    open fun divider(modifier: Modifier): Boolean = false

    /** The type and colour of a heading inside a list, null for the page's own. */
    @Composable
    open fun listHeading(): TextStyle? = null

    /** The colour of the icon at the start of a settings row, null for the theme's. */
    @Composable
    open fun rowIcon(): Color? = null

    /** How the label beside a held scroller is written. */
    @Composable
    open fun scrollStyle(label: String): ScrollStyle = materialScrollStyle()

    /**
     * Goes on the strip at the end side of a long list: the thumb of its scroller and, while a finger holds that, the
     * track and the reader's place on it. [spots] is read while drawing.
     */
    @Composable
    open fun scrollTrack(spots: () -> ScrollSpots): Modifier = materialScrollTrack(spots)

    /** Goes on the label: what it stands on. The list's end side is [gap] from it, read while drawing. */
    @Composable
    open fun scrollLabel(gap: () -> Float): Modifier = materialScrollLabel()

    /** The look's drawing of [icon], null for the app's own. */
    @Composable
    open fun icon(icon: LookIcon, selected: Boolean): ImageVector? = null
}

/**
 * [whole] goes round a message and its action, [message] and [action] on each; the action is [actionWidth] wide at least.
 * It comes by [opening]. Its text is [ink] and its action [accent], unspecified for the look's.
 */
class ToastStyle(
    val whole: Modifier,
    val opening: Reveal,
    val message: Modifier = Modifier,
    val action: Modifier = Modifier,
    val actionWidth: Dp = 48.dp,
    val ink: Color = Color.Unspecified,
    val accent: Color = Color.Unspecified,
)

/** [modifier] goes on the field, which is [margin] from the sides. */
class LookField(val container: Color, val shape: Shape, val margin: Dp, val modifier: Modifier)

/** Over a [LookParts.labelled] field: [text], which is [spoken] so, in the [color] its state has. It [isLive] while typed in. */
class LookLabel(val text: AnnotatedString, val spoken: String, val color: Color, val isLive: Boolean) {
    @Composable
    internal fun Draw(style: TextStyle, modifier: Modifier = Modifier) = Text(
        text = text,
        modifier = modifier.clearAndSetSemantics { this.text = AnnotatedString(spoken) },
        color = color,
        style = style,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** The state of a tick box ([isChoice] false) or of one of several choices. */
enum class LookMark(val isChoice: Boolean, val isOn: Boolean) {
    OFF(false, false),
    ON(false, true),

    /** Left out on purpose, in filters. */
    NOT(false, true),
    UNCHOSEN(true, false),
    CHOSEN(true, true),
}

/** The icons the looks draw themselves. */
enum class LookIcon {
    HOME,
    LIBRARY,
    UPDATES,
    HISTORY,
    BROWSE,
    MORE,
    SEARCH,
    FILTER,
    DOWNLOAD,
    BOOKMARK,
    FAVOURITE,
    BACK,
}

internal val LocalLookParts = staticCompositionLocalOf { Look.MATERIAL.style.parts }

// The hooks, called by the app's own parts

/** A filter's mark in a row that says its state: included, excluded or, at null, not used. */
@Composable
fun lookFilterMark(included: Boolean?, enabled: Boolean = true): Boolean = LocalLookParts.current.mark(
    mark = when (included) {
        true -> LookMark.ON
        false -> LookMark.NOT
        null -> LookMark.OFF
    },
    onClick = null,
    modifier = Modifier,
    enabled = enabled,
)

/** A filter's row content, with its name. */
@Composable
fun lookFilter(label: String, state: TriState, enabled: Boolean): Boolean {
    val included = when (state) {
        TriState.DISABLED -> null
        TriState.ENABLED_IS -> true
        TriState.ENABLED_NOT -> false
    }
    if (!lookFilterMark(included, enabled)) return false
    Text(
        text = label,
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else DISABLED_ALPHA),
        style = MaterialTheme.typography.bodyMedium,
    )
    return true
}

@Composable
fun lookSlider(
    value: Int,
    onValueChange: (Int) -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    range: IntProgression,
    steps: Int,
    onValueChangeFinished: (() -> Unit)?,
    interactionSource: MutableInteractionSource,
): Boolean = LocalLookParts.current.slider(
    value,
    onValueChange,
    modifier,
    enabled,
    range,
    steps,
    onValueChangeFinished,
    interactionSource,
)

@Composable
fun lookTabs(tabs: List<String>, pager: PagerState, onSelect: (Int) -> Unit, modifier: Modifier = Modifier): Boolean =
    LocalLookParts.current.tabs(tabs, pager, onSelect, modifier)

@Composable
fun lookHeader(
    titleContent: @Composable () -> Unit,
    modifier: Modifier,
    backgroundColor: Color?,
    navigateUp: (() -> Unit)?,
    navigationIcon: ImageVector?,
    actions: @Composable RowScope.() -> Unit,
    isActionMode: Boolean,
    onCancelActionMode: () -> Unit,
    scrollBehavior: TopAppBarScrollBehavior?,
): Boolean = key(isActionMode) {
    LocalLookParts.current.header(
        titleContent,
        modifier.turns(isActionMode),
        backgroundColor,
        navigateUp,
        navigationIcon,
        actions,
        isActionMode,
        onCancelActionMode,
        scrollBehavior,
    )
}

@Composable
fun lookTitle(title: String?, subtitle: String?, modifier: Modifier): Boolean =
    LocalLookParts.current.title(title, subtitle, modifier)

/** The top of a bottom sheet, and what moves the window it is in. */
@Composable
fun lookSheetTop(): Boolean {
    SheetWindow()
    return LocalLookParts.current.sheetTop()
}

@Composable
fun lookEmpty(
    message: String,
    actions: List<EmptyScreenAction>?,
    modifier: Modifier,
    content: (@Composable () -> Unit)? = null,
): Boolean = LocalLookParts.current.empty(message, actions, modifier, content)

/** Under this a page is too low for a check where its loading sign was. */
val LOW_PAGE = 400.dp

/** What stands over a [content] that takes the place of a loading sign is said as it appears. */
internal fun Modifier.saidOver(content: Any?): Modifier =
    if (content == null) this else semantics { liveRegion = LiveRegionMode.Polite }

@Composable
fun lookLoading(modifier: Modifier): Boolean {
    KeepsLastTab()
    return LocalLookParts.current.loading(modifier)
}

@Composable
fun lookLoadingAt(): Float = LocalLookParts.current.loadingAt

@Composable
fun lookPull(state: PullToRefreshState, refreshing: Boolean, modifier: Modifier, behind: Dp = 0.dp): Boolean =
    LocalLookParts.current.pull(state, refreshing, behind, modifier)

@Composable
fun lookWorkLine(still: Boolean, modifier: Modifier): Boolean = LocalLookParts.current.workLine(still, modifier)

@Composable
fun lookBadge(text: String?, icon: ImageVector?, color: Color, contentColor: Color, modifier: Modifier): Boolean =
    LocalLookParts.current.badge(text, icon, color, contentColor, modifier)

@Composable
fun lookBadgeShape(or: Shape): Shape = LocalLookParts.current.badgeShape() ?: or

@Composable
fun lookPill(text: String, style: TextStyle, modifier: Modifier): Boolean =
    LocalLookParts.current.pill(text, style, modifier)

@Composable
fun lookGroupHeading(text: String, modifier: Modifier): Boolean = LocalLookParts.current.groupHeading(text, modifier)

@Composable
fun lookSheetHeading(text: String): Boolean = LocalLookParts.current.sheetHeading(text)

@Composable
fun lookCoverShape(or: Shape): Shape = LocalLookParts.current.coverShape() ?: or

@Composable
fun lookSheetShape(or: Shape): Shape = LocalLookParts.current.sheetShape() ?: or

@Composable
fun lookSelected(): Modifier? = LocalLookParts.current.selected()

@Composable
fun lookListHeading(): TextStyle? = LocalLookParts.current.listHeading()

@Composable
fun lookRowIcon(or: Color): Color = LocalLookParts.current.rowIcon() ?: or

@Composable
fun lookIcon(icon: LookIcon, selected: Boolean): ImageVector? = LocalLookParts.current.icon(icon, selected)

@Composable
fun lookIcon(icon: LookIcon, or: ImageVector, selected: Boolean = false): ImageVector = lookIcon(icon, selected) ?: or

@Composable
fun lookSegments(
    labels: List<String>,
    selected: Int,
    modifier: Modifier = Modifier,
    onSelect: (Int) -> Unit,
): Boolean = LocalLookParts.current.segments(labels, selected, onSelect, modifier)

@Composable
fun lookCard(modifier: Modifier, content: @Composable ColumnScope.() -> Unit): Boolean =
    LocalLookParts.current.card(modifier, content)

@Composable
fun lookCardItem(modifier: Modifier, content: @Composable ColumnScope.() -> Unit): Boolean =
    LocalLookParts.current.cardItem(modifier, content)

@Composable
fun lookSection(title: String?, content: @Composable ColumnScope.() -> Unit): Boolean =
    LocalLookParts.current.section(title, content)

@Composable
fun lookTag(text: String, color: Color, modifier: Modifier): Boolean = LocalLookParts.current.tag(text, color, modifier)

@Composable
fun lookProgress(progress: () -> Float, modifier: Modifier): Boolean =
    LocalLookParts.current.progress(progress, modifier, isStill = false)

@Composable
fun lookToast(hasAction: Boolean): ToastStyle = LocalLookParts.current.toast(hasAction)

@Composable
fun lookToastLeaving(gone: () -> Float): Modifier = LocalLookParts.current.toastLeaving(gone)

@Composable
fun lookField(focused: Boolean): LookField? = LocalLookParts.current.field(focused)

/** A form's field: [name] with whose its value is ([mark]) over what stands in it. */
@Composable
fun lookLabelled(
    name: String,
    modifier: Modifier = Modifier,
    mark: String? = null,
    spokenMark: String? = mark,
    isLive: Boolean = false,
    isWrong: Boolean = false,
    content: @Composable () -> Unit,
) = LocalLookParts.current.labelled(lookLabel(name, mark, spokenMark, isLive, isWrong), modifier, content)

/** The label alone, over what isn't in a field. */
@Composable
fun LookLabelText(name: String, modifier: Modifier = Modifier, mark: String? = null, spokenMark: String? = mark) =
    lookLabel(name, mark, spokenMark, isLive = false, isWrong = false)
        .Draw(MaterialTheme.typography.bodyMedium, modifier)

@Composable
private fun lookLabel(name: String, mark: String?, spokenMark: String?, isLive: Boolean, isWrong: Boolean): LookLabel {
    val colors = lookColors
    val text = buildAnnotatedString {
        append(name)
        if (mark != null) {
            append(' ')
            withStyle(SpanStyle(color = if (isWrong) Color.Unspecified else colors.accent)) { append("· $mark") }
        }
    }
    val color = when {
        isWrong -> MaterialTheme.colorScheme.error
        isLive -> colors.accent
        else -> colors.mid
    }
    return LookLabel(text, listOfNotNull(name, spokenMark).joinToString(), color, isLive || isWrong)
}

@Composable
fun lookLabelledGap(): Dp = LocalLookParts.current.labelledGap

@Composable
fun lookMargin(or: Dp): Dp = LocalLookParts.current.margin ?: or

/** What marks a filter that is on, null for the app's yellow. */
@Composable
fun lookActive(): Color? = if (LocalLook.current == Look.MATERIAL) null else lookColors.accent
