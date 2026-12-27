package neiro.look

import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import neiro.look.cut.AppCutParts
import neiro.look.line.AppLineParts

/** A look's [Parts], and the reader's menu, which each look still lays out itself. */
internal abstract class AppLookParts : Parts() {

    /** Everything the reader's menu shows over the page; false where Mihon's own is to show. */
    @Composable
    open fun readerBars(bars: LookReaderBars): Boolean = false

    /** How a series' page comes out of the list. */
    @Composable
    abstract fun opening(): OpeningPart

    /** How that page fills in. */
    @Composable
    abstract fun arrival(): ArrivalPart
}

internal val Look.appParts: AppLookParts
    get() = when (this) {
        Look.MATERIAL -> MaterialParts
        Look.LINE -> AppLineParts
        Look.CUT -> AppCutParts
    }

internal val LocalAppLookParts = staticCompositionLocalOf<AppLookParts> { MaterialParts }

internal val appLook: AppLookParts
    @Composable get() = LocalAppLookParts.current

/** A long name is set smaller before it is cut. */
internal fun titleSize(style: TextStyle): TextAutoSize =
    TextAutoSize.StepBased(style.fontSize * 0.75f, style.fontSize, 1.sp)
