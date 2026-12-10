package neiro.bgm

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import okio.Buffer
import java.io.IOException

/**
 * Fetches a track with the request the source builds for it (`HttpSource.musicRequest`), asked for each time the
 * cache has to go upstream, so a short-lived signed url is made right before it's used and never stored. The
 * [DataSpec] it's opened with keeps its cache key, position and length; its uri is a stand-in.
 */
@OptIn(UnstableApi::class)
class MusicDataSource(
    private val http: DataSource,
    private val request: suspend () -> Request,
) : DataSource by http {

    override fun open(dataSpec: DataSpec): Long {
        val request = try {
            runBlocking { request() }
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            throw IOException("Couldn't build the music request", e)
        }
        val fetch = MusicFetch.of(request)
        return http.open(
            dataSpec.buildUpon()
                .setUri(fetch.url)
                .setHttpMethod(fetch.method)
                .setHttpBody(fetch.body)
                .setHttpRequestHeaders(fetch.headers + dataSpec.httpRequestHeaders)
                .build(),
        )
    }
}

/** What of an OkHttp [Request] goes into a [DataSpec]. */
@OptIn(UnstableApi::class)
class MusicFetch(
    val url: String,
    /** A `DataSpec.HTTP_METHOD_*`. */
    val method: Int,
    val body: ByteArray?,
    val headers: Map<String, String>,
) {
    companion object {
        fun of(request: Request): MusicFetch {
            val method = when (request.method) {
                "GET" -> DataSpec.HTTP_METHOD_GET
                "POST" -> DataSpec.HTTP_METHOD_POST
                "HEAD" -> DataSpec.HTTP_METHOD_HEAD
                else -> throw IOException("Unsupported music request method ${request.method}")
            }
            val body = request.body
            val headers = buildMap {
                body?.contentType()?.let { put("Content-Type", it.toString()) }
                putAll(request.headers.toMap())
            }
            return MusicFetch(
                url = request.url.toString(),
                method = method,
                body = body?.let { Buffer().also(it::writeTo).readByteArray() },
                headers = headers,
            )
        }

        // Several values of one name joined, as HTTP allows; Cookie's with its own separator
        private fun okhttp3.Headers.toMap(): Map<String, String> = names().associateWith { name ->
            values(name).joinToString(if (name.equals("Cookie", ignoreCase = true)) "; " else ", ")
        }
    }
}
