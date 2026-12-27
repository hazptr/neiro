package neiro.network

import kotlinx.coroutines.asContextElement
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
}
