// Mihon's sealed TopLevelRoute takes subclasses only in its own package
@file:Suppress("PackageDirectoryMismatch")

package eu.kanade.tachiyomi.ui.home

import androidx.compose.animation.graphics.res.animatedVectorResource
import androidx.compose.animation.graphics.res.rememberAnimatedVectorPainter
import androidx.compose.animation.graphics.vector.AnimatedImageVector
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import eu.kanade.tachiyomi.R
import kotlinx.serialization.Serializable
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Download
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/** Neiro's Home tab, `neiro.home.HomeTab`. */
@Serializable
data object HomeRoute : TopLevelRoute {
    @Composable
    override fun options(isSelected: Boolean): TabOptions {
        val image = AnimatedImageVector.animatedVectorResource(R.drawable.neiro_animated_home)
        return TabOptions(
            title = stringResource(MR.strings.neiro_home),
            icon = rememberAnimatedVectorPainter(image, isSelected),
        )
    }
}

/** The download queue as a tab, when the user puts it in the bar. */
@Serializable
data object DownloadsRoute : TopLevelRoute {
    @Composable
    override fun options(isSelected: Boolean) = TabOptions(
        title = stringResource(MR.strings.pref_category_downloads),
        icon = rememberVectorPainter(MaterialSymbols.Rounded.Download),
    )
}
