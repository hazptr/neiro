package neiro.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.scene.Scene
import androidx.navigation3.scene.SceneStrategy
import androidx.navigation3.scene.SceneStrategyScope
import mihon.core.navigation.LocalNavigator
import mihon.core.navigation.MangaRoute
import mihon.core.navigation.Navigator
import neiro.look.LocalPaneWidth
import neiro.look.Widths
import neiro.look.appLook
import neiro.look.line.EdgedPane
import neiro.look.lookColors
import neiro.look.windowWidth
import tachiyomi.presentation.core.util.collectAsState

/** Whether a series opens beside the app's places, and the one that [open]s there now. */
internal class Beside(val open: Long?)

/** On the places' side only; null where a series opens over them. */
internal val LocalBeside = compositionLocalOf<Beside?> { null }

/** The places with the series opened from them at their end. One scene with and without it, so the places stay put. */
private data class BesideScene(
    override val entries: List<NavEntry<NavKey>>,
    override val previousEntries: List<NavEntry<NavKey>>,
    private val open: Long?,
) : Scene<NavKey> {
    override val key: Any = entries.first().contentKey

    override val content: @Composable () -> Unit = {
        val sides = WindowInsets.systemBars.union(WindowInsets.displayCutout)
        val series = entries.getOrNull(1)
        val window = windowWidth()
        val pane = Widths.series(window)
        val navigator = LocalNavigator.current
        Row(Modifier.fillMaxSize()) {
            Box(
                Modifier
                    .weight(1f)
                    .clipToBounds()
                    .then(
                        if (series == null) {
                            Modifier
                        } else {
                            Modifier.consumeWindowInsets(sides.only(WindowInsetsSides.End))
                        },
                    ),
            ) {
                CompositionLocalProvider(
                    LocalBeside provides remember(open) { Beside(open) },
                    LocalPaneWidth provides if (series == null) null else window - pane,
                    LocalNavigator provides remember(navigator) { navigator.swapping { it is MangaRoute } },
                ) { EdgedPane(start = false, end = series != null) { entries.first().Content() } }
            }
            if (series != null) {
                Spacer(Modifier.fillMaxHeight().width(appLook.paneEdge).background(lookColors.rule))
                SeriesPane(series, Modifier.width(pane).consumeWindowInsets(sides.only(WindowInsetsSides.Start)))
            }
        }
    }
}

@Composable
private fun SeriesPane(series: NavEntry<NavKey>, modifier: Modifier) {
    val enters = remember { Animatable(1f) }
    LaunchedEffect(Unit) { enters.animateTo(0f, tween(220, easing = FastOutSlowInEasing)) }
    CompositionLocalProvider(LocalPaneWidth provides Widths.series(windowWidth())) {
        AnimatedContent(
            targetState = series,
            modifier = modifier.clipToBounds().graphicsLayer {
                alpha = 1 - enters.value
                translationX = enters.value * 48.dp.toPx()
            },
            transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(100)) },
            contentKey = { it.contentKey },
            label = "series",
        ) { entry -> EdgedPane(start = true, end = false) { entry.Content() } }
    }
}

/** Puts a series opened from the places at their end, where that is wanted and there is room for both. */
private class BesideStrategy(private val navigator: Navigator, private val fits: Boolean) : SceneStrategy<NavKey> {
    override fun SceneStrategyScope<NavKey>.calculateScene(entries: List<NavEntry<NavKey>>): Scene<NavKey>? {
        if (!fits) return null
        val series = navigator.routes.take(entries.size).drop(1).map { it as? MangaRoute ?: return null }
        if (series.isEmpty()) return BesideScene(entries, emptyList(), null)
        // Back from a series opened from another goes to that one
        return BesideScene(listOf(entries.first(), entries.last()), entries.dropLast(1), series.last().mangaId)
    }
}

@Composable
fun rememberBesideStrategy(navigator: Navigator): SceneStrategy<NavKey> {
    val wanted by remember { HomePreferences.instance }.seriesBeside.collectAsState()
    val fits = wanted && windowWidth() >= Widths.BESIDE
    return remember(navigator, fits) { BesideStrategy(navigator, fits) }
}
