package neiro.bgm

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.okhttp.OkHttpDataSource
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.Request
import java.io.IOException

/**
 * Fetches a track with the request the source builds for it (`HttpSource.musicRequest`), asked for each time the
 * cache has to go upstream, so a short-lived signed url is made right before it's used and never stored. The
 * [DataSpec] it's opened with keeps its cache key, position and length; its uri is a stand-in.
 *
 * The source's request goes to [client] as built, tags included, with only what Media3 adds on top (see
 * [withMedia3Headers]).
 */
@OptIn(UnstableApi::class)
class MusicDataSource private constructor(
    private val calls: SourceCalls,
    private val http: DataSource,
    private val request: suspend () -> Request,
) : DataSource by http {

    constructor(client: Call.Factory, request: suspend () -> Request) : this(SourceCalls(client), request)

    private constructor(calls: SourceCalls, request: suspend () -> Request) :
        this(calls, OkHttpDataSource.Factory(calls).createDataSource(), request)

    override fun open(dataSpec: DataSpec): Long {
        val request = try {
            runBlocking { request() }
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            throw IOException("Couldn't build the music request", e)
        }
        calls.sourceRequest = request
        return http.open(dataSpec.buildUpon().setUri(request.url.toString()).build())
    }

    /** Not delegated by itself, as Java gives it a default. */
    override fun getResponseHeaders(): Map<String, List<String>> = http.responseHeaders

    /** Sends the source's request in place of the one Media3 builds from the [DataSpec]. */
    private class SourceCalls(private val client: Call.Factory) : Call.Factory {
        @Volatile
        var sourceRequest: Request? = null

        override fun newCall(request: Request): Call =
            client.newCall(checkNotNull(sourceRequest).withMedia3Headers(request))
    }
}

/**
 * This request with the headers [media3] adds: its Range always, the rest only where this request has none of
 * that name, apart from Icy-MetaData, which a browser never sends. Url, method, body and tags stay this request's.
 */
fun Request.withMedia3Headers(media3: Request): Request {
    val headers = headers.newBuilder().removeAll("Range")
    for ((name, value) in media3.headers) {
        if (name.equals("Icy-MetaData", ignoreCase = true)) continue
        if (name.equals("Range", ignoreCase = true) || header(name) == null) headers.add(name, value)
    }
    return newBuilder().headers(headers.build()).build()
}
