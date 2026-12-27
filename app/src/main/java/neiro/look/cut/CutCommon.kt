package neiro.look.cut

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import eu.kanade.tachiyomi.data.coil.toPx
import neiro.look.NamedCover
import neiro.look.lookColors
import tachiyomi.domain.manga.model.MangaCover

// What Cut's screens share: covers, titles that fit, and the font's own marks

/** A cover, straight; one that is missing is an empty page with the series' [title]. */
@Composable
internal fun CutCover(cover: MangaCover, title: String, modifier: Modifier) {
    val ink = lookColors.ink
    NamedCover(
        cover = cover,
        title = title,
        modifier = modifier,
        shape = CoverCorners,
        style = { isWide -> CutType.heading.sized(if (isWide) 20.sp else 15.sp).fitted(title) },
        // White paper on a white page, black on black
        edge = Modifier.drawWithContent {
            drawContent()
            frame(ink.copy(alpha = 0.12f), 1.dp.toPx())
        },
        blank = {
            Modifier.drawWithCache {
                val drop = size.width * 0.3f
                val top = size.height * 0.72f
                val foot = Path().apply {
                    moveTo(0f, top + drop / 2)
                    lineTo(size.width, top - drop / 2)
                    lineTo(size.width, size.height)
                    lineTo(0f, size.height)
                    close()
                }
                onDrawBehind { drawPath(foot, ink, alpha = 0.12f) }
            }
        },
    )
}

/** A series' title: as large as fits two lines. */
@Composable
internal fun SeriesTitle(title: String, modifier: Modifier, maxLines: Int = 2) {
    val style = CutType.series.fitted(title)
    val share = style.fontSize.value / CutType.series.fontSize.value
    Text(
        text = title,
        modifier = modifier.semantics { heading() },
        color = lookColors.ink,
        style = style.copy(lineHeight = 1.06.em),
        autoSize = TextAutoSize.StepBased(22.sp * share, 38.sp * share, 2.sp),
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}
