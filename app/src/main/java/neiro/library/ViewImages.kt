package neiro.library

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import coil3.imageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Precision
import coil3.size.Scale
import coil3.toBitmap
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.data.backup.models.BackupCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber
import logcat.LogPriority
import neiro.data.db.NeiroDb
import neiro.data.db.NeiroTables
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.model.Manga
import java.io.File
import java.io.IOException
import java.util.UUID

/** A view's own image: the cover of a library series, or a picture from the device copied into the app's storage. */
sealed interface ViewImage {
    /** The cover of the series [source] and [url]; while that series isn't in the library, the view's mosaic. */
    data class Series(val source: Long, val url: String) : ViewImage

    /** The picture [file] in the app's storage ([ViewImages.file]); while it is missing, the view's mosaic. */
    data class Picture(val file: String) : ViewImage
}

/** A view's image in a backup: its series by source and url, or its picture's bytes. */
@Serializable
class BackupViewImage(
    @ProtoNumber(1) var source: Long = 0,
    @ProtoNumber(2) var url: String? = null,
    @ProtoNumber(3) var picture: ByteArray? = null,
)

/**
 * The images views show instead of their mosaic, by view id: user categories' in [NeiroTables.CategoryImage] (a row
 * goes with its category or its series), All's and the default category's in preferences. Pictures are files in [dir];
 * one no view uses is deleted.
 */
@SingleIn(AppScope::class)
class ViewImages(
    private val db: NeiroDb,
    private val dir: File,
    preferenceStore: PreferenceStore,
) {
    @Inject
    constructor(db: NeiroDb, context: Context, preferenceStore: PreferenceStore) :
        this(db, File(context.filesDir, DIR), preferenceStore)

    /** All's and the default category's choices, which go with the app's settings (a picture's file stays behind). */
    private val prefs = mapOf(
        LibraryViews.ALL_ID to preferenceStore.getString(ALL_KEY, ""),
        0L to preferenceStore.getString(DEFAULT_KEY, ""),
    )

    /** Held while pictures are written or swept, so a sweep never takes a picture whose row is still to come. */
    private val files = Mutex()

    /** The image of each view that has one, now and after each change; a deleted category's goes with it. */
    fun observe(): Flow<Map<Long, ViewImage>> = combine(
        listOf(categoryChanges()) + prefs.values.map { pref -> pref.changes().map { } },
    ) { }
        .map { files.withLock { get().also(::sweepLocked) } }
        .distinctUntilChanged()
        .flowOn(Dispatchers.IO)

    private fun categoryChanges(): Flow<Unit> = callbackFlow {
        val listener = db.onMihonChange("category", NeiroTables.CategoryImage.name) { trySend(Unit) }
        send(Unit)
        awaitClose { listener.close() }
    }.conflate()

    /** The image of each view that has one. */
    suspend fun get(): Map<Long, ViewImage> {
        val rows = db.query("SELECT category_id, source_id, url, file FROM $TABLE WHERE category_id > 0") {
            val image = image(getLong(1), getString(2), getString(3))
            image?.let { getLong(0)!! to it }
        }
        return buildMap {
            rows.forEach { it?.let { (id, image) -> put(id, image) } }
            prefs.forEach { (id, pref) -> decodePref(pref.get())?.let { put(id, it) } }
        }
    }

    /** The picture file named [name]. */
    fun file(name: String): File = File(dir, name)

    /** Shows [viewId]'s mosaic again. */
    suspend fun setAutomatic(viewId: Long) = set(viewId, null)

    /** Shows [manga]'s cover for [viewId]. */
    suspend fun setSeries(viewId: Long, manga: Manga) = set(viewId, ViewImage.Series(manga.source, manga.url))

    /**
     * Copies the picture at [uri] into the app's storage, cropped to a square at the size a view's tile needs, and
     * shows it for [viewId]. Returns false, changing nothing, when the picture can't be read or written.
     */
    suspend fun setPicture(context: Context, viewId: Long, uri: Uri): Boolean {
        val bitmap = decode(context, uri) ?: return false
        return try {
            files.withLock {
                val name = withContext(Dispatchers.IO) {
                    write { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
                }
                set(viewId, ViewImage.Picture(name), locked = true)
            }
            true
        } catch (e: IOException) {
            logcat(LogPriority.WARN, e) { "View picture not stored" }
            false
        }
    }

    /**
     * Points the views that show [from]'s cover at [to] instead: a migration replaced the series with a new one.
     */
    suspend fun moveSeries(from: Manga, to: Manga) {
        if (from.source == to.source && from.url == to.url) return
        db.transaction {
            db.execute(
                "UPDATE $TABLE SET source_id = ?, url = ? WHERE source_id = ? AND url = ?",
                to.source,
                to.url,
                from.source,
                from.url,
            )
            db.changed(NeiroTables.CategoryImage)
        }
        val old = ViewImage.Series(from.source, from.url)
        prefs.values.forEach { pref ->
            if (decodePref(pref.get()) == old) pref.set(encodePref(ViewImage.Series(to.source, to.url)))
        }
    }

    private suspend fun set(viewId: Long, image: ViewImage?, locked: Boolean = false) {
        val pref = prefs[viewId]
        if (pref != null) {
            pref.set(encodePref(image))
        } else {
            db.transaction {
                if (image == null) {
                    db.execute("DELETE FROM $TABLE WHERE category_id = ?", viewId)
                } else if (db.queryOne("SELECT 1 FROM category WHERE id = ?", viewId) { } != null) {
                    insert(viewId, image)
                }
                db.changed(NeiroTables.CategoryImage)
            }
        }
        if (locked) sweepLocked(get()) else sweep()
    }

    private suspend fun insert(categoryId: Long, image: ViewImage) {
        val series = image as? ViewImage.Series
        db.execute(
            "INSERT INTO $TABLE(category_id, source_id, url, file) VALUES (?, ?, ?, ?) " +
                "ON CONFLICT(category_id) DO UPDATE SET source_id = excluded.source_id, url = excluded.url, " +
                "file = excluded.file",
            categoryId,
            series?.source,
            series?.url,
            (image as? ViewImage.Picture)?.file,
        )
    }

    /** Writes a new picture file with [content] and returns its name; throws [IOException] when it can't. */
    private fun write(content: (java.io.OutputStream) -> Unit): String {
        dir.mkdirs()
        val name = "${UUID.randomUUID()}.jpg"
        val temp = File(dir, "$name.tmp")
        try {
            temp.outputStream().use(content)
            if (!temp.renameTo(File(dir, name))) throw IOException("Couldn't write $name")
        } catch (e: IOException) {
            temp.delete()
            throw e
        }
        return name
    }

    /** Deletes the pictures no view uses, reading the views' images under the same lock as the writes. */
    private suspend fun sweep() = files.withLock { sweepLocked(get()) }

    /** Deletes the pictures no view in [images] uses. */
    private fun sweepLocked(images: Map<Long, ViewImage>) {
        val used = images.values.mapNotNullTo(HashSet()) { (it as? ViewImage.Picture)?.file }
        dir.listFiles()?.filter { it.name !in used }?.forEach { it.delete() }
    }

    /** Sets each backed-up category's [BackupCategory.neiroImage] from its [BackupCategory.id]: series, or bytes. */
    suspend fun fillBackup(backups: List<BackupCategory>) = files.withLock {
        // Under the lock the sweep takes, so a picture read here isn't deleted meanwhile
        val images = get()
        // The default category's choice goes with the app's settings, as All's does
        backups.filter { it.id > 0 }.forEach { backup ->
            backup.neiroImage = when (val image = images[backup.id]) {
                is ViewImage.Series -> BackupViewImage(source = image.source, url = image.url)
                is ViewImage.Picture -> file(image.file).takeIf { it.isFile }
                    ?.let { BackupViewImage(picture = withContext(Dispatchers.IO) { it.readBytes() }) }
                null -> null
            }
        }
    }

    /**
     * Gives the restored categories the images [backups] carry, by name, after Mihon restored the categories. A
     * category that has an image keeps it. A series needn't be in the library yet: it shows once it is.
     */
    suspend fun restore(backups: List<BackupCategory>) {
        val withImage = backups.filter { it.neiroImage != null }
        if (withImage.isEmpty()) return
        files.withLock {
            // Pictures first, outside the transaction; one a category turns out not to take is swept below
            val images = withImage.mapNotNull { backup ->
                val saved = backup.neiroImage!!
                val url = saved.url
                val picture = saved.picture
                val image = when {
                    url != null -> ViewImage.Series(saved.source, url)
                    picture != null -> ViewImage.Picture(withContext(Dispatchers.IO) { write { it.write(picture) } })
                    else -> return@mapNotNull null
                }
                backup.name to image
            }
            db.transaction {
                // Mihon matches categories by name, the last in order on a duplicate (associateBy in MangaRestorer)
                val ids = db.query("SELECT id, name FROM category WHERE id > 0 ORDER BY `order`") {
                    getString(1)!! to getLong(0)!!
                }.toMap()
                val taken = db.query("SELECT category_id FROM $TABLE") { getLong(0)!! }.toMutableSet()
                images.forEach { (name, image) ->
                    val id = ids[name]?.takeIf { it !in taken } ?: return@forEach
                    insert(id, image)
                    taken += id
                }
                db.changed(NeiroTables.CategoryImage)
            }
            sweepLocked(get())
        }
    }

    private suspend fun decode(context: Context, uri: Uri): Bitmap? {
        val request = ImageRequest.Builder(context)
            .data(uri)
            // A tile shows it cropped to a square: the short side at the size it needs, the rest cropped below
            .size(PICTURE_SIZE, PICTURE_SIZE)
            .scale(Scale.FILL)
            .precision(Precision.EXACT)
            .allowHardware(false)
            .memoryCachePolicy(CachePolicy.DISABLED)
            .diskCachePolicy(CachePolicy.DISABLED)
            .build()
        val result = context.imageLoader.execute(request)
        if (result !is SuccessResult) {
            logcat(LogPriority.WARN) { "View picture unreadable: $uri" }
            return null
        }
        return centreSquare(result.image.toBitmap())
    }

    /** [bitmap]'s centre square, at most [PICTURE_SIZE] on a side. */
    private fun centreSquare(bitmap: Bitmap): Bitmap {
        val side = minOf(bitmap.width, bitmap.height)
        val square = if (bitmap.width == bitmap.height) {
            bitmap
        } else {
            Bitmap.createBitmap(bitmap, (bitmap.width - side) / 2, (bitmap.height - side) / 2, side, side)
        }
        return if (side > PICTURE_SIZE) Bitmap.createScaledBitmap(square, PICTURE_SIZE, PICTURE_SIZE, true) else square
    }

    companion object {
        private const val TABLE = "neiro_category_image"
        private const val DIR = "neiro_view_images"
        const val ALL_KEY = "pref_neiro_library_all_image"
        const val DEFAULT_KEY = "pref_neiro_library_default_image"

        /** The side of a stored picture, in pixels: a tile is 64 dp, so this covers 4x screens. */
        private const val PICTURE_SIZE = 256

        private fun image(source: Long?, url: String?, file: String?): ViewImage? = when {
            source != null && url != null -> ViewImage.Series(source, url)
            file != null -> ViewImage.Picture(file)
            else -> null
        }

        /** All's or the default category's [image] as its preference keeps it: empty for none. */
        fun encodePref(image: ViewImage?): String = when (image) {
            is ViewImage.Series -> "series\n${image.source}\n${image.url}"
            is ViewImage.Picture -> "file\n${image.file}"
            null -> ""
        }

        /** All's or the default category's image from its preference [value]; null for none or one it can't read. */
        fun decodePref(value: String): ViewImage? {
            val parts = value.split('\n', limit = 3)
            return when (parts.firstOrNull()) {
                "series" -> parts.getOrNull(1)?.toLongOrNull()?.let { source ->
                    parts.getOrNull(2)?.let { ViewImage.Series(source, it) }
                }
                "file" -> parts.getOrNull(1)?.let { ViewImage.Picture(it) }
                else -> null
            }
        }
    }
}

@ContributesTo(AppScope::class)
interface ViewImagesGraph {
    val viewImages: ViewImages
}
