package neiro.look.line

import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Close
import neiro.look.LookIcon
import neiro.look.lookColors
import neiro.look.lookIcon
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/** How far the page under the header has scrolled, 0 at its top to 1. */
private val LocalHeaderScroll = compositionLocalOf<(() -> Float)?> { null }

/** The title large until the page scrolls; then it steps down and the line appears under it. */
@Composable
internal fun LineHeader(
    titleContent: @Composable () -> Unit,
    modifier: Modifier,
    backgroundColor: Color?,
    navigateUp: (() -> Unit)?,
    navigationIcon: ImageVector?,
    actions: @Composable RowScope.() -> Unit,
    isActionMode: Boolean,
    onCancelActionMode: () -> Unit,
    scrollBehavior: TopAppBarScrollBehavior?,
) {
    val colors = lookColors
    val scrolled: () -> Float = remember(scrollBehavior) {
        { scrollBehavior?.state?.let { (-it.contentOffset / SCROLL).coerceIn(0f, 1f) } ?: 0f }
    }
    val container = backgroundColor ?: colors.bg
    val line = {
        val shown = when {
            isActionMode -> 1f
            // A bar that fades in over its page has its line with it
            scrollBehavior == null -> backgroundColor?.alpha ?: 0f
            else -> scrolled()
        }
        val color = if (isActionMode) colors.accent else colors.rule
        color.copy(alpha = color.alpha * shown)
    }
    TopAppBar(
        modifier = modifier.meetsEdges(line) { size.height - LineThin.toPx() / 2 }.drawWithContent {
            drawContent()
            restLine(0f, size.width, size.height - LineThin.toPx() / 2, line())
        },
        navigationIcon = {
            if (isActionMode) {
                IconButton(onClick = onCancelActionMode) {
                    Icon(MaterialSymbols.Rounded.Close, stringResource(MR.strings.action_cancel))
                }
            } else {
                navigateUp?.let {
                    IconButton(onClick = it) {
                        Icon(
                            imageVector = navigationIcon ?: lookIcon(LookIcon.BACK, MaterialSymbols.Rounded.Close),
                            contentDescription = stringResource(MR.strings.action_bar_up_description),
                        )
                    }
                }
            }
        },
        title = {
            CompositionLocalProvider(
                LocalHeaderScroll provides if (isActionMode) ({ 1f }) else scrolled,
                content = titleContent,
            )
        },
        actions = actions,
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = container,
            scrolledContainerColor = container,
        ),
        scrollBehavior = scrollBehavior,
    )
}

@Composable
internal fun LineTitle(title: String?, subtitle: String?, modifier: Modifier) {
    val scrolled = LocalHeaderScroll.current
    val colors = lookColors
    if (subtitle != null || scrolled == null) {
        Column(modifier) {
            title?.let {
                Text(it, style = LineType.group, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            subtitle?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.mid,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.basicMarquee(repeatDelayMillis = 2_000),
                )
            }
        }
        return
    }
    title ?: return
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    // The size the title fits at
    var fitted by remember { mutableFloatStateOf(BIG) }
    BasicText(
        text = title,
        modifier = modifier
            .padding(start = 4.dp)
            .semantics { heading() }
            .graphicsLayer {
                val scale = lerp(1f, (SMALL / fitted).coerceAtMost(1f), scrolled())
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin(if (rtl) 1f else 0f, 0.5f)
            },
        style = MaterialTheme.typography.headlineLarge.copy(color = colors.ink),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        autoSize = TextAutoSize.StepBased(minFontSize = SMALL.sp, maxFontSize = BIG.sp, stepSize = 2.sp),
        onTextLayout = { fitted = it.layoutInput.style.fontSize.value },
    )
}

private const val BIG = 34f
private const val SMALL = 22f

/** How far a page scrolls, in px, until its header is the small one. */
private const val SCROLL = 120f
