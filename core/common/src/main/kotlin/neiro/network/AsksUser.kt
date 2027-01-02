package neiro.network

import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okio.AsyncTimeout
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeSource

/**
 * Something the user does and looks at, like a page he opened. Only requests made in its [context] may ask him to pass a
 * site's check: any other one fails there. Once a check wasn't passed, nothing of the same asks him again. Nor does what
 * he hasn't [seen] yet, like a chapter loaded ahead. One [isInBackground] only gets a line he may tap, and the queue
 * keeps which sites he turned down there. One of a [page] asks only while he is on it.
 */
class AsksUser(
    @Volatile private var isSeen: Boolean = true,
    val isInBackground: Boolean = false,
    private val page: AskingPage? = null,
) {

    @Volatile
    var isTurnedDown = false
        private set

    val mayAsk: Boolean get() = isSeen && !isTurnedDown && page?.isLeft != true

    val context: CoroutineContext get() = here.asContextElement(this)

    fun turnDown() {
        if (isInBackground) return
        // Not before he could
        if (mayAsk) isTurnedDown = true
    }

    /** He has come to it. What he turned down stays so. */
    fun seen() {
        isSeen = true
    }

    /** He opens it, or wants it once more. */
    fun again() {
        isSeen = true
        isTurnedDown = false
    }

    companion object {
        internal val here = ThreadLocal<AsksUser?>()

        /** For what goes on by itself, as a whole job: [inBackground] throws when its caller is canceled as it ends. */
        val background: CoroutineContext = AsksUser(isInBackground = true).context

        /** Runs [block] as what goes on by itself: a library update, a download, a cover. */
        suspend fun <T> inBackground(block: suspend () -> T): T = withContext(background) { block() }

        /** What the code that runs now belongs to, null for anything in the background. */
        fun here(): AsksUser? = here.get()

        /** What [call] was made for. */
        fun of(call: Call): AsksUser? = call.tag(AsksUser::class)
    }
}

/** A page that loads for the user. What it still loads once he [isLeft] it asks him nothing until he is back. */
class AskingPage {
    @Volatile
    var isLeft = false

    /** For a part of it that he can turn down by itself. */
    fun asker() = AsksUser(page = this)
}

/** Notes for each call what it was made for. One that is made on the way of another, as for a token, is for the same. */
fun OkHttpClient.Builder.followAsker(): OkHttpClient.Builder = eventListenerFactory {
    AsksUser.here()?.let(::MadeFor) ?: EventListener.NONE
}.addInterceptor { chain ->
    val before = AsksUser.here()
    AsksUser.here.set(AsksUser.of(chain.call()))
    try {
        chain.proceed(chain.request())
    } finally {
        AsksUser.here.set(before)
    }
}

/** Runs [block] as something the user does now and looks at, on the page that has it if it belongs to one. */
suspend fun <T> askingUser(block: suspend () -> T): T {
    val asker = AsksUser.here() ?: AsksUser()
    asker.again()
    return withContext(asker.context) { block() }
}

/** A call takes no note yet while it is made, only once it starts. */
private class MadeFor(private val asker: AsksUser) : EventListener() {
    override fun callStart(call: Call) {
        val _ = call.tag(AsksUser::class) { asker }
    }
}

/**
 * Waits until this is down, for [within] at most and only as long as it [isWanted]. The time limit of [call] stands
 * still meanwhile: a check passed in the last second counts too.
 */
fun CountDownLatch.awaitUser(
    call: Call,
    within: Duration = 3.minutes,
    isWanted: () -> Boolean = { !call.isCanceled() },
) = call.withoutLimit {
    val end = TimeSource.Monotonic.markNow() + within
    while (isWanted() && end.hasNotPassedNow()) {
        if (await(LOOKS_EVERY_MS, TimeUnit.MILLISECONDS)) break
    }
}

/** Runs [block] with the time limit of this call standing still. */
internal inline fun Call.withoutLimit(block: () -> Unit) {
    val limit = timeout() as? AsyncTimeout
    val _ = limit?.exit()
    try {
        block()
    } finally {
        limit?.enter()
    }
}

internal const val LOOKS_EVERY_MS = 250L
