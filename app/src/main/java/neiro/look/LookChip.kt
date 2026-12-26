package neiro.look

import androidx.compose.foundation.combinedClickable
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp

/** A filter or choice above a list or in a sheet; [modifier] has the state's semantics. */
internal class LookChip(
    /** Empty for one that is only its [icon]. */
    val label: String,
    val role: Role,
    val onClick: () -> Unit,
    val selected: Boolean = false,
    val modifier: Modifier = Modifier,
    val enabled: Boolean = true,
    /** Null while it doesn't show. */
    val icon: ImageVector? = null,
    /** An [icon] comes and goes, and the chip may keep its width. */
    val hasIconRoom: Boolean = false,
    val struckThrough: Boolean = false,
    /** Something needs a look. */
    val warning: Boolean = false,
    val onLongClick: (() -> Unit)? = null,
    val onLongClickLabel: String? = null,
    /** What accessibility services call it, null for its [label]. */
    val contentDescription: String? = null,
    val onClickLabel: String? = null,
    /** Of one of [PlaceWords]: caps the label. */
    val maxWidth: Dp = Dp.Infinity,
    /** Of one of [PlaceWords]: what isn't right about it, for a mark at its end. */
    val note: String? = null,
)

/** The touch of [chip], and what it says to accessibility services. */
@Composable
internal fun Modifier.chipTouch(chip: LookChip): Modifier = combinedClickable(
    enabled = chip.enabled,
    role = chip.role,
    onClickLabel = chip.onClickLabel,
    onLongClickLabel = chip.onLongClickLabel,
    onLongClick = chip.onLongClick,
    onClick = chip.onClick,
).semantics {
    chip.contentDescription?.let { contentDescription = it }
    if (chip.selected) selected = true
}.then(chip.modifier)
