package neiro.messages

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Something said, [of] what was asked to be shown, for [left] ms more. */
internal class Said(val of: Any, val text: String, var left: Long, val byAndroid: () -> Unit) {
    /** Shown and read out already, on a page before. */
    var isReadOut = false
}

/** What messages show on: the page [P] in front. */
internal interface MessageScreen<P> {
    /** Shows [said] on [page] and nowhere else, null for nothing any more; false if it can't be shown there. */
    fun show(page: P, said: Said?): Boolean

    /** Nothing shows, at once. */
    fun clear()
}

/**
 * Whose turn it is: messages show one after another on the page in front. One that hasn't been there long enough when
 * that goes away waits for the next; what hasn't been seen at all is Android's if none comes. Everything here is on one thread.
 */
internal class MessageTurns<P : Any>(
    private val scope: CoroutineScope,
    private val screen: MessageScreen<P>,
    private val now: () -> Long,
) {
    private val waiting = ArrayDeque<Said>()
    private var current: Said? = null
    private var began = 0L
    private var page: P? = null
    private var isComing = false
    private var timer: Job? = null

    /** Whether any window of the app can be seen. */
    var isVisible = false
        private set

    fun say(said: Said) {
        if (!isVisible) return said.byAndroid()
        val last = waiting.lastOrNull() ?: current
        when {
            last?.text != said.text -> waiting += said

            // The same again: it only stays longer
            last === current -> current = said

            else -> waiting[waiting.lastIndex] = said
        }
        if (current == null || current === said) goOn()
    }

    fun cancel(of: Any) {
        waiting.removeAll { it.of === of }
        if (current?.of !== of) return
        current = null
        if (page == null) screen.clear()
        goOn()
    }

    fun becomesVisible() {
        isVisible = true
    }

    /** A page comes, and will be [arrived]. */
    fun coming() {
        isComing = true
        timer?.takeIf { page == null }?.cancel()
    }

    fun arrived(page: P) {
        isComing = false
        if (page == this.page) return
        this.page = page
        goOn()
    }

    /** The page in front isn't any more. */
    fun left() {
        isComing = false
        val page = page
        val said = current
        if (page != null && said != null) {
            said.left -= now() - began
            if (said.left < LEAST_MS) {
                // Read
                current = null
                val _ = screen.show(page, null)
            }
        }
        this.page = null
        goOn()
    }

    /** Nothing of the app can be seen any more. */
    fun gone() {
        isVisible = false
        leaveToAndroid()
    }

    private fun goOn() {
        timer?.cancel()
        val page = page
        if (page == null) {
            if (!isComing && (current != null || waiting.isNotEmpty())) {
                timer = scope.launch {
                    delay(LEAST_MS)
                    leaveToAndroid()
                }
            }
            return
        }
        val said = current ?: waiting.removeFirstOrNull()
        current = said
        if (!screen.show(page, said)) {
            this.page = null
            return goOn()
        }
        if (said == null) return
        said.isReadOut = true
        began = now()
        timer = scope.launch {
            delay(said.left)
            current = null
            goOn()
        }
    }

    private fun leaveToAndroid() {
        timer?.cancel()
        screen.clear()
        val left = listOfNotNull(current) + waiting
        current = null
        waiting.clear()
        left.filterNot { it.isReadOut }.forEach { it.byAndroid() }
    }

    private companion object {
        /** How long the next page may take, and what is worth showing there of a message's time. */
        const val LEAST_MS = 1_000L
    }
}
