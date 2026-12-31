package neiro.trackers

import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.IOException

/** Sites that answer with what [set] gave them for a path, and with a 404 for any other. */
internal class AnsweringSites {
    private val answers = HashMap<String, Pair<Int, String>>()
    val asked = mutableListOf<Request>()

    /** Set, no request gets through. */
    var broken: IOException? = null

    val client: OkHttpClient = OkHttpClient.Builder().addInterceptor(
        Interceptor { chain ->
            asked += chain.request()
            broken?.let { throw it }
            val (code, body) = answers[chain.request().url.encodedPath] ?: (404 to "{}")
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("")
                .body(body.toResponseBody()).build()
        },
    ).build()
    val http = SiteHttp(client)

    operator fun set(path: String, answer: String) = set(path, 200, answer)

    fun set(path: String, code: Int, answer: String) {
        answers[path] = code to answer
    }
}

internal fun at(id: Long, url: String = "") = Place(id, url, sourceId = 1)
