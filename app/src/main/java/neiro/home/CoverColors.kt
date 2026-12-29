package neiro.home

import android.content.Context
import android.util.LruCache
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.materialkolor.PaletteStyle
import com.materialkolor.ktx.DynamicScheme
import com.materialkolor.ktx.themeColor
import com.materialkolor.toColorScheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import neiro.look.KeepsLastTab
import neiro.look.LookMotion
import neiro.look.lookColors
import tachiyomi.domain.manga.model.MangaCover
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.min

/** A button's colours, in the tone of a cover once it [isLoaded]; the theme's until then and for grey covers. */
@Immutable
internal data class CoverColors(val container: Color, val content: Color, val isLoaded: Boolean)

@Composable
internal fun rememberCoverColors(cover: MangaCover): CoverColors {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val isDark = scheme.background.luminance() < 0.5f
    val seed by produceState(CoverSeeds.get(cover), cover) {
        value =
            CoverSeeds.load(context, cover) ?: CoverSeeds.Seed(null)
    }
    return remember(seed, isDark, scheme.primary) {
        val colour = seed?.colour ?: return@remember CoverColors(scheme.primary, scheme.onPrimary, seed != null)
        CoverSeeds.colours.get(colour to isDark)?.let { return@remember it }
        // The scheme made for the colour, as calm as a theme's own, so the text on it is readable on any cover
        val own = DynamicScheme(seedColor = colour, isDark = isDark, style = PaletteStyle.TonalSpot)
            .toColorScheme(isAmoled = false)
        CoverColors(own.primary, own.onPrimary, isLoaded = true).also {
            val _ = CoverSeeds.colours.put(colour to isDark, it)
        }
    }
}

/** [cover]'s colours, without any until they're known, and moving when they change. */
@Composable
internal fun movingCoverColors(cover: MangaCover): CoverColors {
    val colors = lookColors
    val to = rememberCoverColors(cover).let { if (it.isLoaded) it else CoverColors(colors.mid, colors.bg, false) }
    KeepsLastTab(!to.isLoaded)
    val spec = if (to.isLoaded) tween<Color>(LookMotion.FILL_MS) else snap()
    val container by animateColorAsState(to.container, spec, label = "coverColor")
    val content by animateColorAsState(to.content, spec, label = "coverText")
    return CoverColors(container, content, to.isLoaded)
}

private object CoverSeeds {

    /** [colour] is null for a cover without one. */
    class Seed(val colour: Color?)

    private val seeds = LruCache<MangaCover, Seed>(32)

    /** By colour and whether the theme is dark: a scheme takes long to work out for every row that shows it. */
    val colours = LruCache<Pair<Color, Boolean>, CoverColors>(32)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun get(cover: MangaCover): Seed? = seeds.get(cover)

    private val loading = ConcurrentHashMap<MangaCover, Deferred<Seed?>>()

    /** Every row of a page asks at once, and it takes long: they all get the same one. */
    suspend fun load(context: Context, cover: MangaCover): Seed? = get(cover) ?: loading.computeIfAbsent(cover) {
        scope.async {
            try {
                find(context, cover)?.also { seeds.put(cover, it) }
            } finally {
                loading.remove(cover)
            }
        }
    }.await()

    private suspend fun find(context: Context, cover: MangaCover): Seed? {
        val request = ImageRequest.Builder(context).data(cover).size(96).allowHardware(false).build()
        val result = SingletonImageLoader.get(context).execute(request) as? SuccessResult ?: return null
        val colour = result.image.toBitmap().asImageBitmap().themeColor(fallback = Color.Transparent)
        return Seed(colour.takeIf { it.alpha > 0 && isColourful(it) })
    }

    private fun isColourful(colour: Color): Boolean {
        val most = max(colour.red, max(colour.green, colour.blue))
        return most > 0 && (most - min(colour.red, min(colour.green, colour.blue))) / most > 0.15f
    }
}
