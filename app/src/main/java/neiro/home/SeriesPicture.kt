package neiro.home

import android.graphics.Bitmap
import android.graphics.Rect
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import neiro.look.KeepsLastTab
import neiro.look.appLook
import neiro.look.lookColors
import neiro.preview.Banner
import neiro.preview.BannerPicture
import neiro.preview.rememberBanner
import neiro.ui.keepHorizontalSwipes
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import java.io.File
import kotlin.math.roundToInt

/** Where the pictures are in the window. */
@Stable
internal class PictureFrame {
    var rect: Rect? = null
}

internal fun Modifier.framing(frame: PictureFrame): Modifier = onGloballyPositioned {
    val at = it.positionInWindow()
    frame.rect = Rect(
        at.x.roundToInt(),
        at.y.roundToInt(),
        at.x.roundToInt() + it.size.width,
        at.y.roundToInt() + it.size.height,
    )
}

@Composable
internal fun Pictures(
    series: List<HomeSeries>,
    pager: PagerState,
    frame: PictureFrame,
    actions: HomeActions,
    modifier: Modifier,
) {
    // Another series read last takes the first place: the picture that was on screen fades out over it
    val shown = remember { ShownSeries() }
    val first = series.firstOrNull()?.mangaId
    val leaving = remember(first) { shown.series?.takeIf { it.mangaId != first }?.let(::Leaving) }
    val current = series.getOrNull(pager.currentPage)
    SideEffect { shown.series = current }
    if (leaving != null) LaunchedEffect(leaving) { leaving.alpha.animateTo(0f, tween(PICTURE_FADE)) }
    Box(modifier.framing(frame)) {
        HorizontalPager(
            state = pager,
            modifier = Modifier
                .fillMaxSize()
                .then(if (series.size > 1) Modifier.keepHorizontalSwipes() else Modifier),
            beyondViewportPageCount = 1,
            key = { series.getOrNull(it)?.mangaId ?: it },
        ) { page ->
            val item = series.getOrNull(page) ?: return@HorizontalPager
            TouchPicture(item, frame, actions, Modifier.fillMaxSize()) {
                SeriesPicture(item, Modifier.fillMaxSize())
            }
        }
        if (leaving != null && leaving.alpha.value > 0f) {
            SeriesPicture(leaving.series, Modifier.fillMaxSize().graphicsLayer { alpha = leaving.alpha.value })
        }
    }
}

/** A [picture] of [series], which is at [frame]: a tap reads on, holding it opens the menu, whose actions TalkBack lists. */
@Composable
internal fun TouchPicture(
    series: HomeSeries,
    frame: PictureFrame,
    actions: HomeActions,
    modifier: Modifier,
    picture: @Composable () -> Unit,
) {
    val label = stringResource(MR.strings.neiro_home_continue).takeUnless { series.isUpToDate || series.isMissing }
    val menu = menuOf(series, actions)
    val named = menu.map { stringResource(it.label) to it.onClick }
    HomeMenuBox(menu, modifier) { openMenu ->
        Box(
            Modifier
                .fillMaxSize()
                .semantics {
                    customActions = named.map { (name, run) ->
                        CustomAccessibilityAction(name) {
                            run()
                            true
                        }
                    }
                }
                .seriesClick(series.title, label, openMenu) {
                    actions.read(series, series.page?.file?.let(PageImages::get), frame.rect)
                },
        ) { picture() }
    }
}

/** The series whose picture was on screen last. */
private class ShownSeries {
    var series: HomeSeries? = null
}

@Stable
private class Leaving(val series: HomeSeries) {
    val alpha = Animatable(1f)
}

/**
 * The page [series] was left on, or its banner, or its cover, filling the space. Another one fades in over it. [named]:
 * with its name where the cover is missing.
 */
@Composable
internal fun SeriesPicture(series: HomeSeries, modifier: Modifier, named: Boolean = false) {
    val file = series.page?.file
    // Read when it isn't in memory
    val loaded by produceState<Loaded?>(null, file) {
        value = file?.let { Loaded(it, PageImages.load(it)) }
    }
    val image = file?.let { PageImages.get(it) ?: loaded?.takeIf { read -> read.file == it }?.image }
    val banner = rememberBanner(series.cover.sourceId, series.banner)
    val shown = when {
        image != null -> Shown.Page(file, image, series.page.crop)
        file != null && loaded?.file != file -> null
        banner != null -> Shown.Wide(banner)
        else -> Shown.Cover
    }
    KeepsLastTab(shown == null)
    // Another one fades in over the one before, which stays under it until then: no dip in between
    val layers = remember { mutableStateListOf<Layer>().apply { if (shown != null) add(Layer(shown, Animatable(1f))) } }
    LaunchedEffect(shown) {
        if (shown == null || layers.lastOrNull()?.picture == shown) return@LaunchedEffect
        val layer = Layer(shown, Animatable(if (layers.isEmpty()) 1f else 0f))
        layers += layer
        layer.alpha.animateTo(1f, tween(PICTURE_FADE))
        layers.removeAll { it !== layer }
    }
    Box(modifier) {
        layers.forEach { layer ->
            key(layer) {
                Box(Modifier.fillMaxSize().graphicsLayer { alpha = layer.alpha.value }) {
                    ShownPicture(series, layer.picture, named)
                }
            }
        }
    }
}

private class Layer(val picture: Shown, val alpha: Animatable<Float, AnimationVector1D>)

@Composable
private fun ShownPicture(series: HomeSeries, picture: Shown, named: Boolean) {
    when (picture) {
        is Shown.Page -> KeptPicture(picture.image, picture.crop, Modifier.fillMaxSize())
        is Shown.Wide -> BannerPicture(picture.banner, Modifier.fillMaxSize())
        Shown.Cover -> CoverPicture(series, named)
    }
}

@Composable
private fun CoverPicture(series: HomeSeries, named: Boolean) {
    var isMissing by remember(series.cover) { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().background(lookColors.ink.copy(alpha = 0.08f))) {
        AsyncImage(
            model = series.cover,
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
            alignment = UPPER_PART,
            onError = { isMissing = true },
        )
        if (named && isMissing) {
            Text(
                text = series.title,
                modifier = Modifier.padding(12.dp).clearAndSetSemantics {},
                color = lookColors.mid,
                style = appLook.fitted(MaterialTheme.typography.titleLarge, series.title),
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** What shows of a cover cut to a low picture: faces are in its upper half. */
private val UPPER_PART: Alignment = BiasAlignment(0f, -0.5f)

/** What a hero's picture is. */
private sealed interface Shown {
    data object Cover : Shown
    data class Wide(val banner: Banner) : Shown
    data class Page(val file: File, val image: Bitmap, val crop: PageCrop) : Shown
}

private class Loaded(val file: File, val image: Bitmap?)

private const val PICTURE_FADE = 220
