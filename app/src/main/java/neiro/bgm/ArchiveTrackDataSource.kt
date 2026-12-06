package neiro.bgm

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import com.hippo.unifile.UniFile
import mihon.core.archive.ArchiveReader
import mihon.core.archive.archiveReader
import java.io.IOException
import java.io.InputStream

private const val ARCHIVE_SCHEME = "neiro-bgm-archive"
private const val PARAM_ARCHIVE = "archive"
private const val PARAM_ENTRY = "entry"

/** A uri [ArchiveTrackDataSource] plays: [entry] of the downloaded archive at [archive]. */
fun archiveTrackUri(archive: Uri, entry: String): String = Uri.Builder()
    .scheme(ARCHIVE_SCHEME)
    .authority("track")
    .appendQueryParameter(PARAM_ARCHIVE, archive.toString())
    .appendQueryParameter(PARAM_ENTRY, entry)
    .build()
    .toString()

fun isArchiveTrackUri(uri: Uri): Boolean = uri.scheme == ARCHIVE_SCHEME

/**
 * Streams a track straight out of a downloaded archive, so it is never held whole in memory or
 * copied anywhere. Entries are read in order: a seek reopens the entry and reads up to the position,
 * so it costs time linear in the position; the restart of a loop costs nothing.
 */
@OptIn(UnstableApi::class)
class ArchiveTrackDataSource(private val context: Context) : BaseDataSource(/* isNetwork = */ false) {

    class Factory(private val context: Context) : DataSource.Factory {
        override fun createDataSource(): DataSource = ArchiveTrackDataSource(context)
    }

    private var uri: Uri? = null
    private var archive: ArchiveReader? = null
    private var stream: InputStream? = null
    private var reader: WholeBufferReader? = null
    private var bytesRemaining = C.LENGTH_UNSET.toLong()
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        val archiveUri = dataSpec.uri.getQueryParameter(PARAM_ARCHIVE)?.let(Uri::parse)
        val entry = dataSpec.uri.getQueryParameter(PARAM_ENTRY)
        if (archiveUri == null || entry == null) {
            throw DataSourceException(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND)
        }
        try {
            val file = UniFile.fromUri(context, archiveUri)
                ?: throw DataSourceException(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND)
            val archive = file.archiveReader(context).also { archive = it }
            val stream = archive.getInputStream(entry)
                ?: throw DataSourceException(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND)
            this.stream = stream
            val reader = WholeBufferReader(stream).also { reader = it }
            if (reader.skip(dataSpec.position) < dataSpec.position) {
                throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
            }
        } catch (e: DataSourceException) {
            throw e
        } catch (e: Exception) {
            throw DataSourceException(e, PlaybackException.ERROR_CODE_IO_UNSPECIFIED)
        }
        bytesRemaining = dataSpec.length
        opened = true
        transferStarted(dataSpec)
        return bytesRemaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT
        val wanted = if (bytesRemaining ==
            C.LENGTH_UNSET.toLong()
        ) {
            length
        } else {
            minOf(length.toLong(), bytesRemaining).toInt()
        }
        val read = try {
            reader!!.read(buffer, offset, wanted)
        } catch (e: IOException) {
            throw DataSourceException(e, PlaybackException.ERROR_CODE_IO_UNSPECIFIED)
        }
        if (read == -1) return C.RESULT_END_OF_INPUT
        if (bytesRemaining != C.LENGTH_UNSET.toLong()) bytesRemaining -= read
        bytesTransferred(read)
        return read
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        uri = null
        reader = null
        try {
            stream?.close()
        } finally {
            stream = null
            // Unmaps the archive the stream reads from, so it goes after the stream
            archive?.close()
            archive = null
            if (opened) {
                opened = false
                transferEnded()
            }
        }
    }
}
