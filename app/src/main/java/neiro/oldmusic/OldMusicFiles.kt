package neiro.oldmusic

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.system.Os
import com.hippo.unifile.UniFile
import mihon.core.archive.ArchiveReader
import mihon.core.archive.archiveReader
import neiro.migration.SafStorage
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** The file work [MusicConverter] needs next to [neiro.downloads.MoveFs]; folders are uris. */
internal interface OldMusicFiles {
    fun open(folder: String, name: String): InputStream

    fun archive(folder: String, name: String): OldArchive

    /** Makes the file [name] of what [block] writes, on the disk once this returns. */
    fun write(folder: String, name: String, block: (OutputStream) -> Unit)

    /** The free bytes where [name] is; null when that can't be told. */
    fun freeSpace(folder: String, name: String): Long?
}

internal interface OldArchive : AutoCloseable {
    /** The names of its files, with their folders. */
    val entries: List<String>

    fun open(entry: String): InputStream
}

internal class SafMusicFiles(private val context: Context) : OldMusicFiles {

    private val storage = SafStorage(context, root = { null })

    private fun uri(folder: String, name: String) =
        Uri.parse(storage.child(folder, name) ?: throw FileNotFoundException(name))

    override fun open(folder: String, name: String): InputStream =
        storage.open(folder, name) ?: throw FileNotFoundException(name)

    override fun archive(folder: String, name: String): OldArchive =
        ReadArchive(UniFile.fromUri(context, uri(folder, name))!!.archiveReader(context))

    override fun write(folder: String, name: String, block: (OutputStream) -> Unit) {
        val got = storage.createFile(folder, name)
        if (got != name) {
            if (got != null) {
                val _ = storage.delete(folder, got)
            }
            throw IOException("Couldn't create $name")
        }
        val file = context.contentResolver.openFileDescriptor(uri(folder, name), "w")
            ?: throw FileNotFoundException(name)
        ParcelFileDescriptor.AutoCloseOutputStream(file).use {
            block(it)
            it.flush()
            it.fd.sync()
        }
    }

    override fun freeSpace(folder: String, name: String): Long? = try {
        context.contentResolver.openFileDescriptor(uri(folder, name), "r")?.use {
            val stat = Os.fstatvfs(it.fileDescriptor)
            stat.f_bavail * stat.f_frsize
        }
    } catch (_: Exception) {
        null
    }

    private class ReadArchive(private val reader: ArchiveReader) :
        OldArchive,
        AutoCloseable by reader {
        override val entries: List<String> by lazy {
            reader.useEntries { entries -> entries.filter { it.isFile }.map { it.name }.toList() }
        }

        override fun open(entry: String): InputStream =
            reader.getInputStream(entry) ?: throw FileNotFoundException(entry)
    }
}
