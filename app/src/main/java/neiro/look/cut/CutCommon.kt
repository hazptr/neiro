package neiro.look.cut

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import eu.kanade.tachiyomi.data.coil.toPx
import neiro.look.lookColors

// What Cut's screens share: covers, titles that fit, and the font's own marks

/** A cover, straight; one that is missing is an empty page with the series' [title], or its frame where that stands next to it. */
@Composable
internal fun CutCover(data: Any?, title: String?, modifier: Modifier = Modifier) {
    var isMissing by remember(data) { mutableStateOf(false) }
    val edge = lookColors.ink.copy(alpha = 0.12f)
    Box(
        modifier
            .aspectRatio(2 / 3f)
            .clip(CoverCorners)
            .background(lookColors.panel)
            // White paper on a white page, black on black
            .drawWithContent {
                drawContent()
                frame(edge, 1.dp.toPx())
            },
    ) {
        if (isMissing) {
            if (title == null) {
                Spacer(Modifier.fillMaxSize().emptyPage(lookColors.ink.copy(alpha = 0.3f)))
            } else {
                MissingCover(title)
            }
        } else {
            AsyncImage(
                model = data,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                onError = { isMissing = true },
            )
        }
    }
}

@Composable
private fun MissingCover(title: String) {
    val colors = lookColors
    BoxWithConstraints(
        Modifier.fillMaxSize().drawWithCache {
            val drop = size.width * 0.3f
            val top = size.height * 0.72f
            val foot = Path().apply {
                moveTo(0f, top + drop / 2)
                lineTo(size.width, top - drop / 2)
                lineTo(size.width, size.height)
                lineTo(0f, size.height)
                close()
            }
            onDrawBehind { drawPath(foot, colors.ink, alpha = 0.12f) }
        },
    ) {
        if (maxWidth < 60.dp) return@BoxWithConstraints
        Text(
            text = title,
            modifier = Modifier.padding(8.dp).clearAndSetSemantics {},
            color = colors.mid,
            style = CutType.heading.sized(if (maxWidth < 100.dp) 15.sp else 20.sp).fitted(title),
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A series' title: as large as fits [maxLines] lines, down to [least]. */
@Composable
internal fun SeriesTitle(
    title: String,
    modifier: Modifier = Modifier,
    most: TextUnit = 38.sp,
    least: TextUnit = 22.sp,
    maxLines: Int = 2,
    onTextLayout: (TextLayoutResult) -> Unit = {},
) {
    val style = CutType.series.fitted(title)
    val share = style.fontSize.value / CutType.series.fontSize.value
    Text(
        text = title,
        modifier = modifier.semantics { heading() },
        color = lookColors.ink,
        style = style.copy(lineHeight = 1.06.em),
        autoSize = TextAutoSize.StepBased(least * share, most * share, 2.sp),
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        onTextLayout = onTextLayout,
    )
}
