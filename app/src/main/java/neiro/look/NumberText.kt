package neiro.look

import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp

/** A chapter's number as text, for looks that don't make a picture of it. The row's name says it to a screen reader. */
@Composable
internal fun NumberText(number: ChapterNumber, modifier: Modifier) = Text(
    text = number.text.orEmpty(),
    modifier = modifier.width(numberWidth()).clearAndSetSemantics {},
    color = if (number.isQuiet) lookColors.mid else lookColors.ink,
    style = MaterialTheme.typography.titleMedium,
    fontWeight = if (number.isHere) FontWeight.Bold else null,
    maxLines = 1,
    softWrap = false,
)

@Composable
internal fun numberWidth(): Dp = with(LocalDensity.current) { 46.sp.toDp() }
