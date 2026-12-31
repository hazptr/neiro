package neiro.look

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** A word that does something, without a button's frame. */
@Composable
internal fun Word(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = lookColors.ink,
    enabled: Boolean = true,
) = Box(
    modifier
        .clip(MaterialTheme.shapes.extraLarge)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .heightIn(min = 48.dp)
        .padding(horizontal = 12.dp),
    contentAlignment = Alignment.Center,
) {
    Text(
        text,
        color = color,
        style = MaterialTheme.typography.labelLarge,
        maxLines = 1,
        overflow = TextOverflow.MiddleEllipsis,
    )
}

@Composable
internal fun Quiet(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = lookColors.mid,
    style: TextStyle = MaterialTheme.typography.bodyMedium,
    maxLines: Int = 1,
    autoSize: TextAutoSize? = null,
) = Text(
    text = text,
    modifier = modifier,
    color = color,
    style = appLook.fitted(style, text),
    autoSize = autoSize,
    maxLines = maxLines,
    overflow = TextOverflow.Ellipsis,
)
