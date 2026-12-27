package neiro.look

import android.text.TextDirectionHeuristics
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.modifiers.TextAutoSizeLayoutScope
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp

// How text keeps to the room it gets, whatever its size, script and direction

/** Text in [style]'s size, smaller where a word would break; [onOneLine] where all of it doesn't fit. */
@Composable
fun wholeWords(style: TextStyle = LocalTextStyle.current, onOneLine: Boolean = false): TextAutoSize =
    WholeWords(style.fontSize, onOneLine)

@Immutable
private data class WholeWords(private val size: TextUnit, private val onOneLine: Boolean) : TextAutoSize {

    override fun TextAutoSizeLayoutScope.getFontSize(constraints: Constraints, text: AnnotatedString): TextUnit {
        if (!constraints.hasBoundedWidth) return size
        fun needs(at: TextUnit) = performLayout(constraints, text, at).multiParagraph.intrinsics
            .let { if (onOneLine) it.maxIntrinsicWidth else it.minIntrinsicWidth }
        var share = 1f
        while (share > LEAST && needs(size * share) > constraints.maxWidth) share -= 0.05f
        return size * share
    }

    private companion object {
        const val LEAST = 0.5f
    }
}

/** As high as [style] is in its own font, where letters from another are higher: what stands in a row stays level. */
@Composable
fun Modifier.asHighAs(style: TextStyle): Modifier {
    val measurer = rememberTextMeasurer(cacheSize = 1)
    val line = measurer.measure("A", style, maxLines = 1).size.height
    return layout { measurable, constraints ->
        val text = measurable.measure(constraints)
        val high = minOf(text.height, line)
        layout(text.width, high) { text.place(0, (high - text.height) / 2) }
    }
}

/** A line that moves along where it is too long, from its own start: English from its left in Arabic too. */
@Composable
fun MovingLine(text: String, style: TextStyle, color: Color = Color.Unspecified) {
    val direction = if (isRtl(text)) LayoutDirection.Rtl else LayoutDirection.Ltr
    CompositionLocalProvider(LocalLayoutDirection provides direction) {
        Text(
            text = text,
            modifier = Modifier.basicMarquee(repeatDelayMillis = 2_000),
            color = color,
            style = style,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Whether [text] goes the other way than the layout. */
@Composable
fun isTurned(text: String): Boolean = isRtl(text) != (LocalLayoutDirection.current == LayoutDirection.Rtl)

private fun isRtl(text: String) = TextDirectionHeuristics.FIRSTSTRONG_LTR.isRtl(text, 0, text.length)

/** Goes before a horizontal [scroll]: where it goes on what it shows fades out, while [isOn]. */
fun Modifier.fadesOn(scroll: ScrollState, isOn: () -> Boolean = { true }): Modifier {
    fun fades() = scroll.maxValue in 1..<Int.MAX_VALUE && isOn()
    return graphicsLayer {
        compositingStrategy = if (fades()) CompositingStrategy.Offscreen else CompositingStrategy.Auto
    }.drawWithContent {
        drawContent()
        if (!fades()) return@drawWithContent
        val width = 24.dp.toPx()
        val area = Size(width, size.height)
        val end = size.width - width
        fromStart {
            if (scroll.value > 0) {
                val brush = Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), 0f, width)
                drawRect(brush, size = area, blendMode = BlendMode.DstIn)
            }
            if (scroll.value < scroll.maxValue) {
                val brush = Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), end, size.width)
                drawRect(brush, Offset(end, 0f), area, blendMode = BlendMode.DstIn)
            }
        }
    }
}

/** No higher than a line of [style]: a script with taller letters would stand out in a row of them. */
fun Modifier.asOneLine(style: TextStyle): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val line = if (style.lineHeight.isSp) style.lineHeight.roundToPx() else placeable.height
    val height = placeable.height.coerceAtMost(line)
    layout(placeable.width, height) { placeable.place(0, (height - placeable.height) / 2) }
}
