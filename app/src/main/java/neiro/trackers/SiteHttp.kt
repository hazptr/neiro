package neiro.trackers

import eu.kanade.tachiyomi.BuildConfig
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.HttpException
import eu.kanade.tachiyomi.network.await
import eu.kanade.tachiyomi.network.interceptor.rateLimit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import neiro.network.Refused
import okhttp3.Headers
import okhttp3.Headers.Companion.headersOf
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Asks a site for JSON, by default with [headers]. */
internal class SiteHttp(private val client: OkHttpClient, private val headers: Headers = headersOf()) {

    /** Null when there is nothing at [url], or it is no address. */
    suspend fun get(url: String): JsonObject? = withContext(Dispatchers.IO) {
        val address = url.toHttpUrlOrNull() ?: return@withContext null
        client.newCall(GET(address, headers)).await().use { answer ->
            when (answer.code) {
                // Kavita's for a series it doesn't have
                204, 404 -> null

                in 200..299 -> Json.decodeFromString(JsonObject.serializer(), answer.body.string())

                in Refused.FINAL -> throw Refused(words(answer.body.string()))

                else -> throw HttpException(answer.code)
            }
        }
    }

    private fun words(body: String): String? = try {
        val said = Json.decodeFromString(JsonObject.serializer(), body)
        listOf("message", "description", "error").firstNotNullOfOrNull { said.text(it) }
    } catch (_: SerializationException) {
        null
    }

    companion object {
        private const val USER_AGENT = "Neiro/${BuildConfig.VERSION_NAME} (https://github.com/hazptr/neiro)"

        /** This client for a public site, which is told who asks. */
        fun OkHttpClient.asNeiro(permits: Int = 5, period: Duration = 10.seconds): OkHttpClient = newBuilder()
            .addInterceptor { it.proceed(it.request().newBuilder().header("User-Agent", USER_AGENT).build()) }
            .rateLimit(permits, period)
            .build()
    }
}

/** What is at [key], null too when it is empty or something else than expected, as all of these. */
internal fun JsonObject.text(key: String): String? = this[key].text()
internal fun JsonObject.number(key: String): Double? = (this[key] as? JsonPrimitive)?.doubleOrNull
internal fun JsonObject.part(key: String): JsonObject? = this[key] as? JsonObject
internal fun JsonObject.parts(key: String): List<JsonObject> =
    (this[key] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
internal fun JsonObject.texts(key: String): List<String> = (this[key] as? JsonArray).orEmpty().mapNotNull { it.text() }

internal fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.contentOrNull?.ifBlank { null }
