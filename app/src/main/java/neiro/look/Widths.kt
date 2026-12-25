package neiro.look

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.coerceAtMost
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import mihon.presentation.core.util.isTabletUi

/** How wide things are in a window [of] a width: from [WIDE] on the foot is split, places at its start, reading at its end. */
internal object Widths {
    val WIDE = 600.dp

    /** A series' buttons at the foot's end. */
    fun foot(of: Dp): Dp = (of * 0.36f).coerceIn(400.dp, 480.dp)

    /** [count] places, [touch] high, at the foot's start; [read] has the room it needs beside them. */
    fun places(of: Dp, count: Int, touch: Dp, button: Dp = LEAST_BUTTON): Dp =
        (touch * 1.5f * count + 48.dp).coerceAtMost(of - button)

    /** The button at the foot's end, beside [places]. */
    fun read(of: Dp, places: Dp): Dp = foot(of).coerceAtMost(of - places)

    /** The page beside Home's words and covers, [high]: as much of it as its shape gives, at most half. */
    fun page(of: Dp, high: Dp): Dp = (high * 0.7f).coerceIn(of * 0.34f, of * 0.5f)

    /** From here on a series opens beside the places, at least 420 for them and 400 for it. */
    val BESIDE = 820.dp

    fun series(of: Dp): Dp = foot(of)

    private val LEAST_BUTTON = 240.dp
}

/** The width of the pane this is in, where two stand beside each other. */
internal val LocalPaneWidth = compositionLocalOf<Dp?> { null }

@Composable
@ReadOnlyComposable
internal fun windowWidth(): Dp = LocalPaneWidth.current ?: wholeWindow().width

/** The window itself, whatever stands in it. */
@Composable
@ReadOnlyComposable
internal fun wholeWindow(): DpSize =
    with(LocalDensity.current) { LocalWindowInfo.current.containerSize.toSize().toDpSize() }

/** Whether a series' facts stand beside its chapters. */
@Composable
@ReadOnlyComposable
fun hasColumns(): Boolean = if (LocalPaneWidth.current != null) windowWidth() >= 720.dp else isTabletUi()

/** The window has room for two things side by side: a tablet, a phone on its side, but not half a screen. */
@Composable
@ReadOnlyComposable
internal fun isWide(): Boolean = windowWidth() >= Widths.WIDE
