package neiro.look

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import tachiyomi.domain.history.model.HistoryWithRelations
import java.time.format.DateTimeFormatter

// The hooks in Mihon's files, besides the shared ones (LookParts) and the reader's (ReaderBars)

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
    SettingsRow(LookSettingsRow(title, subcomponent, icon, onClick, widget, enabled), modifier)
    return true
}

@Composable
fun lookSettingsHeading(title: String, highlighted: Boolean): Boolean {
    if (LocalLook.current == Look.MATERIAL) return false
    SettingsHeading(title, highlighted)
    return true
}

@Composable
fun lookHistoryRow(
    history: HistoryWithRelations,
    timeFormatter: DateTimeFormatter,
    onClickCover: () -> Unit,
    onClickResume: () -> Unit,
    onClickDelete: () -> Unit,
    onClickFavorite: () -> Unit,
    modifier: Modifier,
): Boolean {
    if (LocalLook.current == Look.MATERIAL) return false
    HistoryRow(
        LookHistoryRow(history, timeFormatter, onClickCover, onClickResume, onClickDelete, onClickFavorite),
        modifier,
    )
    return true
}

/** A word of [AppLookParts.words]. */
internal fun lookWord(
    text: String = "",
    selected: Boolean = false,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    contentDescription: String? = null,
    warning: Boolean = false,
    note: String? = null,
    maxWidth: Dp = Dp.Unspecified,
    onClickLabel: String? = null,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    onClick: () -> Unit,
) = LookChip(
    label = text,
    selected = selected,
    role = Role.Tab,
    onClick = onClick,
    modifier = modifier,
    enabled = true,
    icon = icon,
    dropdown = false,
    struckThrough = false,
    onLongClick = onLongClick,
    onLongClickLabel = onLongClickLabel.takeIf { onLongClick != null },
    contentDescription = contentDescription,
    onClickLabel = onClickLabel,
    maxWidth = maxWidth,
    warning = warning,
    note = note,
)
