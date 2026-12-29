package neiro.network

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

    /** Throws [Refused] when the answer [body], which came with [code], turns down what was sent. */
    internal fun checkRefused(code: Int, body: String?) {
        if (isThrowing.get() != true || body == null) return
        if (code in
            Refused.FINAL
        ) {
            throw Refused(SAID.find(body)?.let { Json.decodeFromString<String>(it.groupValues[1]) })
        }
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
