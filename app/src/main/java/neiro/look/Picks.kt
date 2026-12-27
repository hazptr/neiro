package neiro.look

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import dev.icerock.moko.resources.StringResource
import neiro.ui.keepHorizontalSwipes
import tachiyomi.presentation.core.i18n.stringResource

/**
 * [all] side by side; the look marks the one [picked], which is [size] large and has [foot] under it. They share the
 * width, or each takes a [cell] and the row scrolls, first to the one picked.
 */
@Composable
internal fun <T> Picks(
    label: StringResource,
    all: List<T>,
    picked: T,
    title: (T) -> StringResource,
    onPick: (T) -> Unit,
    size: DpSize,
    markOf: @Composable (Density.() -> Rect) -> Modifier,
    foot: Dp,
    side: Dp = 16.dp,
    cell: Dp? = null,
    picture: @Composable (T) -> Unit,
) = BoxWithConstraints(Modifier.padding(top = 8.dp).fillMaxWidth()) {
    val index = all.indexOf(picked)
    val at by animateFloatAsState(index.toFloat(), tween(260, easing = LookEasing), label = "picked")
    val each = cell ?: ((maxWidth - side * 2) / all.size)
    fun middle(place: Float) = side + each * (place + 0.5f)
    val first = with(LocalDensity.current) { (middle(index.toFloat()) - maxWidth / 2).roundToPx() }
    val scroll = rememberScrollState(first.coerceAtLeast(0))
    val mark = markOf {
        val around = Size((size.width + AROUND * 2).toPx(), (size.height + AROUND * 2).toPx())
        Rect(Offset(middle(at).toPx() - scroll.value - around.width / 2, 0f), around)
    }
    val name = stringResource(label)
    Row(
        Modifier
            .fillMaxWidth()
            .clipToBounds()
            .then(mark)
            .keepHorizontalSwipes(scroll)
            .horizontalScroll(scroll, enabled = cell != null)
            .padding(start = side, end = side, bottom = foot)
            .selectableGroup()
            .semantics { contentDescription = name },
    ) {
        all.forEach { item ->
            val itemName = stringResource(title(item))
            Box(
                Modifier
                    .width(each)
                    .clip(MaterialTheme.shapes.medium)
                    .selectable(item == picked, role = Role.RadioButton) { onPick(item) }
                    .semantics { contentDescription = itemName }
                    .padding(vertical = AROUND),
                contentAlignment = Alignment.Center,
            ) { picture(item) }
        }
    }
}

/** Between a picture and the mark around it, with the mark. */
private val AROUND = 7.dp
