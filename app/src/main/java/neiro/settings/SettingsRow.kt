package neiro.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.more.settings.LocalPreferenceHighlighted
import eu.kanade.presentation.more.settings.LocalPreferenceMinHeight
import eu.kanade.presentation.more.settings.widget.highlightBackground
import neiro.look.LocalLook
import neiro.look.Look
import neiro.look.appLook
import neiro.look.lookListHeading
import neiro.more.rowPadding
import tachiyomi.presentation.core.components.material.DISABLED_ALPHA

/** A setting: its name, what it's set to, and its control at the end. */
@Composable
fun lookSettingsRow(
    modifier: Modifier,
    title: String?,
    subcomponent: @Composable (ColumnScope.() -> Unit)?,
    icon: @Composable (() -> Unit)?,
    onClick: (() -> Unit)?,
    widget: @Composable (() -> Unit)?,
    enabled: Boolean,
): Boolean {
    if (LocalLook.current == Look.MATERIAL) return false
    val look = appLook
    val faded = Modifier.alpha(if (enabled) 1f else DISABLED_ALPHA)
    Row(
        modifier = modifier
            .highlightBackground(LocalPreferenceHighlighted.current)
            .heightIn(min = LocalPreferenceMinHeight.current)
            .clickable(enabled = enabled && onClick != null) { onClick?.invoke() }
            .fillMaxWidth()
            // The parts under the title come with 16 at the sides of their own
            .padding(horizontal = look.margin - INNER),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon?.let { Box(Modifier.padding(start = INNER).widthIn(min = 32.dp).then(faded)) { it() } }
        Column(Modifier.weight(1f).padding(vertical = rowPadding(14.dp)).then(faded)) {
            title?.takeIf { it.isNotBlank() }?.let {
                var end by remember { mutableStateOf<Offset?>(null) }
                Text(
                    text = it,
                    onTextLayout = { layout -> end = endOf(layout) },
                    modifier = newSettingDot(it) { end }.padding(horizontal = INNER),
                    style = look.fitted(MaterialTheme.typography.titleMedium, it),
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            subcomponent?.invoke(this)
        }
        widget?.let { Box(Modifier.padding(end = INNER)) { it() } }
    }
    return true
}

@Composable
fun lookSettingsHeading(title: String, highlighted: Boolean): Boolean {
    if (LocalLook.current == Look.MATERIAL) return false
    val look = appLook
    Text(
        text = title,
        modifier = Modifier
            .fillMaxWidth()
            .highlightBackground(highlighted)
            .padding(start = look.margin, end = look.margin, top = 24.dp, bottom = 6.dp)
            .semantics { heading() },
        style = look.fitted(lookListHeading() ?: MaterialTheme.typography.titleMedium, title),
    )
    return true
}

private val INNER = 16.dp
