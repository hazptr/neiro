package neiro.story

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.dp
import neiro.look.PictureEdge
import neiro.look.appLook
import neiro.look.clockHeight
import neiro.look.hasColumns
import neiro.look.lookColors
import neiro.look.movingCoverColors
import neiro.look.rememberStill
import neiro.preview.BannerPicture
import tachiyomi.domain.manga.model.asMangaCover

/**
 * The series' banner behind its page: as wide as that, from the screen's top to a little under the cover's. It goes with
 * whichever side has scrolled further, and leaves where a bar stands over one side only.
 */
@Composable
fun StoryBanner(story: Story) {
    val view = story.view
    val image = story.banner?.image
    // One that came to nothing, or a new address
    LaunchedEffect(image) { if (view.banner != image) view.banner = null }
    val lit = bannerLight(story)
    val clock = clockHeight()
    // Dark signs can't stand on it, and white ones not on the page beside it
    val top = if (!hasClock() && lookColors.bg.luminance() > 0.5f) clock else 0.dp
    val picking = animateFloatAsState(if (story.state.isAnySelected) 1f else 0f, storyFade(BAR_MS), label = "picking")
    val color = movingCoverColors(story.manga.asMangaCover()).container
    SideEffect {
        view.hasBanner = story.banner != null
        view.color = color
    }
    val cover = seriesStart(story.isAtEnd) + appLook.margin + HEADER_COVER / 2
    val edge = appLook.pictureEdge(PictureEdge.HEADER, 0f, color, cover)
    // Wide and low it shows about half of the picture: heads are over the middle
    val part = if (hasColumns()) BiasAlignment(0f, -0.33f) else Alignment.Center
    Crossfade(
        targetState = story.banner,
        modifier = Modifier
            .padding(top = top)
            .fillMaxWidth()
            .height(clock + COVER_TOP + appLook.headerPicture - top)
            .graphicsLayer {
                translationY = -view.gone().coerceAtMost(size.height + top.toPx())
                if (view.pane != null) alpha = 1f - maxOf(view.bar.value, picking.value)
            },
        animationSpec = storyFade(CHANGE_MS),
        label = "banner",
    ) { banner ->
        if (banner != null) {
            BannerPicture(banner, Modifier.fillMaxSize().then(edge).bannerShade(lit::value), part, lit) {
                view.banner = banner.image
            }
        }
    }
}

/** What the banner takes over the chapters beside the series; it comes and goes with it. */
@Composable
internal fun BannerRoom(story: Story) {
    val high = COVER_TOP + appLook.headerPicture
    val share = animateFloatAsState(if (story.banner != null) 1f else 0f, storyFade(CHANGE_MS), label = "room")
    Spacer(
        Modifier.layout { measurable, constraints ->
            // Never nothing: the list would pass over it, and a late one would come in over the screen
            val height = (high.toPx() * share.value).toInt().coerceAtLeast(1)
            val room = measurable.measure(constraints.copy(minHeight = height, maxHeight = height))
            layout(room.width, height) {}
        },
    )
}

/** 1 once the banner is drawn: what stands on it is white then, and it darkened for that. */
@Composable
internal fun bannerLight(story: Story): State<Float> {
    val isDrawn = story.banner != null && story.banner.image == story.view.banner
    return animateFloatAsState(if (isDrawn) 1f else 0f, storyFade(CHANGE_MS), label = "lit")
}

@Composable
internal fun storyFade(millis: Int): FiniteAnimationSpec<Float> = if (rememberStill()) snap() else tween(millis)

/** Darkens a banner evenly, in every theme, for the white signs on it. */
private fun Modifier.bannerShade(shade: () -> Float): Modifier = drawWithContent {
    drawContent()
    fun black(alpha: Float) = Color.Black.copy(alpha = alpha * shade())
    drawRect(Brush.verticalGradient(0f to black(0.6f), 0.65f to black(0.4f), 1f to black(0f)))
}
