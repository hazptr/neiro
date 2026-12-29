package neiro.look

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.CardColors
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProgressIndicatorDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.Constraints

// Material's controls under their own names, drawn by the look when it has one: a file takes part
// by importing them from here

@Composable
fun Switch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val said = if (onCheckedChange != null) {
        modifier
    } else {
        // The row is what is tapped: it says whether it's on
        modifier.semantics {
            role = Role.Switch
            toggleableState = ToggleableState(checked)
        }
    }
    if (LocalLookParts.current.switch(checked, onCheckedChange, said, enabled)) return
    androidx.compose.material3.Switch(checked, onCheckedChange, said, enabled = enabled)
}

/** Between the groups of a page, which Line sets apart by space alone. The edges in sheets and menus are Material's. */
@Composable
fun HorizontalDivider(modifier: Modifier = Modifier) {
    if (LocalLookParts.current.divider(modifier)) return
    androidx.compose.material3.HorizontalDivider(modifier)
}

@Composable
fun Checkbox(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val mark = if (checked) LookMark.ON else LookMark.OFF
    val onClick: (() -> Unit)? = onCheckedChange?.let { { it(!checked) } }
    if (LocalLookParts.current.mark(mark, onClick, modifier, enabled)) return
    androidx.compose.material3.Checkbox(checked, onCheckedChange, modifier, enabled = enabled)
}

@Composable
fun RadioButton(selected: Boolean, onClick: (() -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val mark = if (selected) LookMark.CHOSEN else LookMark.UNCHOSEN
    if (LocalLookParts.current.mark(mark, onClick, modifier, enabled)) return
    androidx.compose.material3.RadioButton(selected, onClick, modifier, enabled = enabled)
}

@Composable
fun FilterChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: (@Composable () -> Unit)? = null,
) {
    if (LocalLookParts.current.choice(selected, onClick, label, modifier, enabled, leadingIcon)) return
    androidx.compose.material3.FilterChip(
        selected = selected,
        onClick = onClick,
        label = label,
        modifier = modifier,
        enabled = enabled,
        leadingIcon = leadingIcon,
    )
}

@Composable
fun SuggestionChip(onClick: () -> Unit, label: @Composable () -> Unit, modifier: Modifier = Modifier) {
    if (LocalLookParts.current.choice(false, onClick, label, modifier, enabled = true, icon = null)) return
    androidx.compose.material3.SuggestionChip(onClick, label, modifier)
}

@Composable
fun ElevatedCard(
    modifier: Modifier = Modifier,
    shape: Shape = CardDefaults.elevatedShape,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (LocalLookParts.current.cardItem(modifier, content)) return
    androidx.compose.material3.ElevatedCard(modifier, shape, content = content)
}

@Composable
fun OutlinedCard(
    modifier: Modifier = Modifier,
    colors: CardColors = CardDefaults.outlinedCardColors(),
    content: @Composable ColumnScope.() -> Unit,
) {
    if (LocalLookParts.current.card(modifier, content)) return
    androidx.compose.material3.OutlinedCard(modifier, colors = colors, content = content)
}

@Composable
fun LinearProgressIndicator(progress: () -> Float, modifier: Modifier = Modifier, isStill: Boolean = false) {
    if (LocalLookParts.current.progress(progress, modifier, isStill)) return
    val color = if (isStill) lookColors.mid else ProgressIndicatorDefaults.linearColor
    // The theme's own can be the page's colour
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    androidx.compose.material3.LinearProgressIndicator(progress, modifier, color, track)
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SmallExtendedFloatingActionButton(
    text: @Composable () -> Unit,
    icon: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    expanded: Boolean = true,
) {
    if (LocalLookParts.current.floatingButton(text, icon, onClick, modifier, expanded)) return
    val named = @Composable {
        icon()
        // Material clears what its text says, and leaves the button without a name
        Box(
            Modifier.layout { measurable, _ ->
                val unseen = measurable.measure(Constraints())
                layout(0, 0) { unseen.place(0, 0) }
            }.drawWithContent {},
        ) { text() }
    }
    androidx.compose.material3.SmallExtendedFloatingActionButton(text, named, onClick, modifier, expanded)
}
