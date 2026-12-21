package neiro.library

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.compose.ui.zIndex
import neiro.home.HomePreferences
import tachiyomi.presentation.core.util.collectAsState

/**
 * The library's search field and category chips float over it: the list runs from the top of the screen under both,
 * its first row starting below them. The top bar sits over the content already (the Scaffold's top padding is its
 * height); the chip row stays in the content's column, drawn over the list, and the list's area reaches up under both.
 * The classic library keeps Mihon's layout.
 */
object FloatingLibraryBars {

    // Whether the chip row is in the library's column. Set while the row composes, before the list after it reads it
    private var chipRowShown by mutableStateOf(false)

    /** Marks the chip row as shown while it is composed. */
    @Composable
    internal fun ChipRowShown() {
        chipRowShown = true
        DisposableEffect(Unit) {
            onDispose { chipRowShown = false }
        }
    }

    /** The chip row's fixed height, drawn over the list after it. */
    internal fun Modifier.floatingChipRow(): Modifier = height(CHIP_ROW_HEIGHT).zIndex(1f)

    /** Extends the library's pull-to-refresh area, and the list in it, up under the top bar and the chip row. */
    @Composable
    fun underBars(contentPadding: PaddingValues): Modifier {
        if (!floating()) return Modifier
        val extra = contentPadding.calculateTopPadding() + chipRow()
        return Modifier.layout { measurable, constraints ->
            val extraPx = extra.roundToPx()
            val placeable = measurable.measure(constraints.offset(vertical = extraPx))
            layout(placeable.width, (placeable.height - extraPx).coerceAtLeast(0)) {
                placeable.place(0, -extraPx)
            }
        }
    }

    /** The pull-to-refresh indicator's padding: below the bars. */
    @Composable
    fun indicatorPadding(contentPadding: PaddingValues): PaddingValues {
        if (!floating()) return PaddingValues(0.dp)
        return PaddingValues(top = contentPadding.calculateTopPadding() + chipRow())
    }

    /** The list's padding: its first row below the bars, its last above the bottom insets. */
    @Composable
    fun listPadding(contentPadding: PaddingValues): PaddingValues {
        val bottom = contentPadding.calculateBottomPadding()
        if (!floating()) return PaddingValues(bottom = bottom)
        return PaddingValues(top = contentPadding.calculateTopPadding() + chipRow(), bottom = bottom)
    }

    private fun chipRow(): Dp = if (chipRowShown) CHIP_ROW_HEIGHT else 0.dp

    @Composable
    private fun floating(): Boolean {
        val classic by remember { HomePreferences.instance.classicLibrary }.collectAsState()
        return !classic
    }

    // A chip's 32 dp and the row's 4 dp above and below
    private val CHIP_ROW_HEIGHT = 40.dp
}
