package neiro.look

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** A chapter's number as text, for looks that don't make a picture of it. The row's name says it to a screen reader. */
@Composable
internal fun NumberText(number: ChapterNumber, color: Color = lookColors.ink) = Text(
    text = number.text.orEmpty(),
    modifier = Modifier.width(numberWidth()).padding(end = 6.dp).clearAndSetSemantics {},
    color = if (number.isQuiet) lookColors.done else color,
    style = MaterialTheme.typography.titleMedium,
    fontWeight = if (number.isHere) FontWeight.Bold else null,
    maxLines = 1,
    softWrap = false,
    // "200.5" fits too, and keeps off what follows
    autoSize = TextAutoSize.StepBased(
        MaterialTheme.typography.titleMedium.fontSize * 0.7f,
        MaterialTheme.typography.titleMedium.fontSize,
        0.5.sp,
    ),
)

@Composable
internal fun numberWidth(): Dp = with(LocalDensity.current) { 46.sp.toDp() }
