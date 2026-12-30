package neiro.browse

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import coil3.BitmapImage
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.transformations
import coil3.size.Size
import coil3.transform.Transformation
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.data.coil.InstalledExtensionIcon
import eu.kanade.tachiyomi.data.coil.InstalledSourceIcon
import eu.kanade.tachiyomi.extension.model.Extension
import neiro.look.appLook
import tachiyomi.domain.source.model.Source
import tachiyomi.source.local.isLocal
import kotlin.math.ceil
import kotlin.math.max

/**
 * The icon [model] loads, in the look's shape. Extensions' icons are mostly a square tile drawn small, with a shadow and
 * corners of its own: that tile is cut out and fills this. Icons of another shape are drawn as they are.
 */
@Composable
internal fun TileIcon(model: Any, modifier: Modifier = Modifier, onError: (() -> Unit)? = null) {
    val context = LocalContext.current
    var failed by remember(model) { mutableStateOf(false) }
    // Until it is loaded, its place
    var isTile by remember(model) { mutableStateOf<Boolean?>(null) }
    val shape = appLook.iconShape
    val colors = MaterialTheme.colorScheme
    AsyncImage(
        model = remember(model, failed) {
            ImageRequest.Builder(context)
                .data(if (failed) R.mipmap.ic_default_source else model)
                .transformations(CutTile)
                .build()
        },
        contentDescription = null,
        onSuccess = { isTile = (it.result.image as? BitmapImage)?.bitmap?.hasAlpha() == false },
        onError = { if (onError != null) onError() else failed = true },
        modifier = when (isTile) {
            true -> modifier.clip(shape).border(1.dp, colors.onSurface.copy(alpha = 0.12f), shape)
            false -> modifier
            null -> modifier.clip(shape).background(colors.onSurface.copy(alpha = 0.08f))
        },
    )
}

@Composable
internal fun SourceTile(source: Source, modifier: Modifier = Modifier) {
    TileIcon(if (source.isLocal()) R.mipmap.ic_local_source else InstalledSourceIcon(source.id), modifier)
}

@Composable
internal fun ExtensionTile(extension: Extension, modifier: Modifier = Modifier, density: Int = 0) {
    val screen = LocalContext.current.resources.displayMetrics.densityDpi
    val model = when (extension) {
        is Extension.Available -> extension.iconUrl

        is Extension.Installed ->
            InstalledExtensionIcon(extension.pkgName, extension.versionCode, max(density, screen))
    }
    TileIcon(model, modifier)
}

/** Leaves the tile of an icon that is one, without the see-through corners; others stay as they are. */
private object CutTile : Transformation() {
    override val cacheKey = "neiro-tile"

    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        if (input.width != input.height) return input
        val tile = findTile(input.width) { x, y -> input[x, y] ushr 24 } ?: return input
        val side = tile.side
        val cut = createBitmap(side, side)
        val canvas = Canvas(cut)
        val paint = Paint()
        // What its own corners leave open takes the colour beside them
        val beside = (side * CORNER).toInt()
        val half = side / 2f
        for (x in listOf(beside, side - 1 - beside)) {
            for (y in listOf(0, side - 1)) {
                paint.color = input[tile.start + x, tile.start + y]
                val left = if (x < half) 0f else half
                val top = if (y < half) 0f else half
                canvas.drawRect(left, top, left + half, top + half, paint)
            }
        }
        val whole = Rect(tile.start, tile.start, tile.start + side, tile.start + side)
        canvas.drawBitmap(input, whole, Rect(0, 0, side, side), null)
        cut.setHasAlpha(false)
        return cut
    }
}

/** A square of [side] pixels, as far from the left as from the top. */
internal data class Tile(val start: Int, val side: Int)

/** The solid square in the middle of an icon [size] square, null when it has none; [alpha] is 0 to 255. */
internal fun findTile(size: Int, alpha: (x: Int, y: Int) -> Int): Tile? {
    val middle = size / 2
    fun solid(x: Int, y: Int) = alpha(x, y) >= 250
    val from = 0 until middle
    val margins = listOf(
        from.firstOrNull { solid(it, middle) },
        from.firstOrNull { solid(middle, it) },
        from.firstOrNull { solid(size - 1 - it, middle) },
        from.firstOrNull { solid(middle, size - 1 - it) },
    ).map { it ?: return null }
    val margin = margins.max()
    if (margin > size * MARGIN || margin - margins.min() > max(1f, size * UNEVEN)) return null
    // The outermost pixels of a tile are often a line of another colour
    val start = if (margin == 0) 0 else margin + ceil(size * RIM).toInt()
    val side = size - 2 * start
    val end = start + side - 1
    val between = (start + side * CORNER).toInt()..(end - side * CORNER).toInt()
    val isTile = between.all { solid(it, start) && solid(it, end) && solid(start, it) && solid(end, it) }
    return if (isTile) Tile(start, side) else null
}

/** Shares of an icon: the most a tile leaves free around it, how much that may differ by side, and what its rim takes. */
private const val MARGIN = 0.18f
private const val UNEVEN = 0.02f
private const val RIM = 0.01f

/** How much of a tile's side its own round corners take at most. */
private const val CORNER = 0.16f
