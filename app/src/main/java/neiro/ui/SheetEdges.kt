package neiro.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import neiro.look.LocalLook
import neiro.look.Look

/** Material's handle of a phone's sheet. The other looks have theirs on every sheet. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MaterialHandle() {
    if (LocalLook.current != Look.MATERIAL) return
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        BottomSheetDefaults.DragHandle(Modifier.clearAndSetSemantics {})
    }
}

/** How high a sheet can be without going up under the clock, some of the page over it. */
@Composable
internal fun underClock(): Dp {
    val clock = WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding()
    return with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } - clock - SHEET_OVER
}

/** Room for the top edge some looks give a sheet. */
private val SHEET_OVER = 40.dp
