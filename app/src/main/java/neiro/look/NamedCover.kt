package neiro.look

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import tachiyomi.domain.manga.model.MangaCover

/**
 * A cover in [shape]; one that is missing is a panel with the series' [title] in [style], which
 * gets whether there is room, on what [blank] draws. Without a [title] it is a dark one, for a white name on it.
 * [edge] goes on both.
 */
@Composable
internal fun NamedCover(
    cover: MangaCover,
    title: String,
    modifier: Modifier,
    shape: Shape,
    style: @Composable (isWide: Boolean) -> TextStyle,
    ground: Color = lookColors.panel,
    edge: Modifier = Modifier,
    blank: @Composable () -> Modifier = { Modifier },
) {
    var isMissing by remember(cover) { mutableStateOf(false) }
    val panel = modifier.coverFlies(cover).aspectRatio(2 / 3f).clip(shape).background(ground).then(edge)
    if (!isMissing) {
        AsyncImage(
            model = cover,
            contentDescription = null,
            modifier = panel,
            contentScale = ContentScale.Crop,
            onError = { isMissing = true },
        )
        return
    }
    if (title.isEmpty()) {
        Box(if (ground.luminance() > 0.5f) panel.background(Color.Black.copy(alpha = 0.3f)) else panel)
        return
    }
    BoxWithConstraints(panel.then(blank())) {
        if (maxWidth < 60.dp) return@BoxWithConstraints
        val named = style(maxWidth >= 100.dp)
        Text(
            text = title,
            // Badges stand over it
            modifier = Modifier.padding(start = 8.dp, top = 30.dp, end = 8.dp, bottom = 8.dp).clearAndSetSemantics {},
            color = lookColors.mid,
            style = named,
            maxLines = 4,
            autoSize = wholeWords(named),
            overflow = TextOverflow.Ellipsis,
        )
    }
}
