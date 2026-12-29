package neiro.network

import eu.kanade.tachiyomi.network.HttpException
import kotlinx.coroutines.asContextElement
import kotlinx.serialization.json.Json
import java.io.IOException
import kotlin.coroutines.CoroutineContext

/**
 * `dataOrElse` answers a GraphQL request that failed like one that found nothing. In a coroutine with [throwing] it
 * throws instead, for a caller that has to know which it was.
 */
object FailedAnswers {

    private val isThrowing = ThreadLocal<Boolean>()

    val throwing: CoroutineContext get() = isThrowing.asContextElement(true)

    internal fun check(message: String) {
        if (isThrowing.get() == true) throw IOException(message)
    }

    /**
     * Throws [Refused] when the answer [body], which came with [code], turns down what was sent. A login that AniList
     * doesn't take any more is a 401 as everywhere, also without [throwing].
     */
    internal fun checkRefused(code: Int, body: String?) {
        if (body == null) return
        val said = SAID.find(body)?.let { Json.decodeFromString<String>(it.groupValues[1]) }
        if (code == 400 && said == "Invalid token") throw HttpException(401)
        if (isThrowing.get() != true) return
        if (code in Refused.FINAL) throw Refused(said)
        // A site that trips over its own words for a value it doesn't take
        if (code == 500 && UNSAYABLE in body) throw Refused(null)
    }

    /** Throws [e], which would only be shown for a moment and without a name. */
    fun pass(e: Exception) {
        if (isThrowing.get() == true) throw e
    }

    private val SAID = Regex(""""message"\s*:\s*("(?:[^"\\]|\\.)*")""")
    private const val UNSAYABLE = """`{code: \"ValidationError\""""
}

/** A site turned down what was sent, in its own [words] if it gave any. It would do so again. */
class Refused(val words: String?) : IOException(words ?: "Refused") {
    companion object {
        /** What it says no with. */
        val FINAL = setOf(400, 405, 406, 409, 410, 413, 415, 422, 451)
    }
}
