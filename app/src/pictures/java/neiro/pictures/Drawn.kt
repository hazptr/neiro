package neiro.pictures

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.intercept.Interceptor
import coil3.request.ErrorResult
import coil3.request.SuccessResult
import tachiyomi.domain.manga.model.MangaCover
import kotlin.random.Random

/** Pictures for the covers, banners and pages of [Shelf], each made from its address and always the same. */
internal object Drawn {

    private val made = HashMap<String, Bitmap>()

    /** Draws every picture the app asks for, at once; a series without an address for its cover has none. */
    fun loader(context: Context): ImageLoader = ImageLoader.Builder(context)
        .components {
            add(
                Interceptor { chain ->
                    val data = chain.request.data
                    if (data is MangaCover && data.url == null) {
                        return@Interceptor ErrorResult(null, chain.request, IllegalStateException("No cover"))
                    }
                    val image = picture(chain.request.data.toString()).asImage()
                    SuccessResult(image, chain.request, DataSource.MEMORY_CACHE)
                },
            )
        }
        .build()

    /** The kind of picture is in its address: "banner", "thumb", "page"; else a cover. */
    fun picture(address: String): Bitmap = made.getOrPut(ADDRESS.find(address)?.value ?: address) {
        when {
            "banner" in address -> scene(address, 960, 360)
            "thumb" in address -> scene(address, 320, 180)
            "page" in address -> page()
            else -> scene(address, 300, 450)
        }
    }

    private fun scene(address: String, width: Int, height: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val random = Random((ADDRESS.find(address)?.value ?: address).hashCode())
        val hue = random.nextInt(360).toFloat()
        fun color(turn: Float, value: Float) = Color.HSVToColor(floatArrayOf((hue + turn) % 360, 0.55f, value))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val foot = height.toFloat()
        paint.shader = LinearGradient(0f, 0f, 0f, foot, color(0f, 0.95f), color(40f, 0.5f), Shader.TileMode.CLAMP)
        canvas.drawPaint(paint)
        paint.shader = null
        paint.color = color(180f, 0.95f)
        canvas.drawCircle(width * random.nextFloat(), foot * 0.35f, minOf(width, height) * 0.2f, paint)
        repeat(4) { hill ->
            paint.color = color(20f * hill, 0.45f - 0.1f * hill)
            canvas.drawCircle(width * random.nextFloat(), foot * (1.25f + 0.1f * hill), foot * 0.55f, paint)
        }
        return bitmap
    }

    /** A page of a manga: black lines on white, which light text over it has to stand. */
    private fun page(): Bitmap {
        val bitmap = Bitmap.createBitmap(720, 1080, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 6f
        }
        canvas.drawRect(24f, 24f, 696f, 420f, paint)
        canvas.drawRect(24f, 444f, 340f, 1056f, paint)
        canvas.drawRect(364f, 444f, 696f, 1056f, paint)
        canvas.drawOval(60f, 60f, 320f, 200f, paint)
        repeat(24) { canvas.drawLine(364f, 444f, 696f, 460f + it * 26f, paint) }
        paint.style = Paint.Style.FILL
        canvas.drawCircle(180f, 760f, 110f, paint)
        return bitmap
    }

    private val ADDRESS = Regex("neiro.invalid/[a-z]+/[0-9]+")
}
