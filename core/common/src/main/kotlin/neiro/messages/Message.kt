package neiro.messages

import android.content.Context
import android.widget.Toast

/** A toast's words, which the app says itself through [host]; without one, or where that can't, Android does. */
class Message(context: Context, val text: String, duration: Int) : Toast(context) {
    private val app = context.applicationContext

    @Volatile
    private var android: Toast? = null

    init {
        setDuration(duration)
    }

    override fun show() {
        if (text.isBlank()) return
        host?.say(this) ?: showByAndroid()
    }

    override fun cancel() {
        host?.cancel(this)
        android?.cancel()
    }

    fun showByAndroid() {
        android = makeText(app, text, duration).also { it.show() }
    }

    /** Called from any thread. */
    interface Host {
        fun say(message: Message)
        fun cancel(message: Message)
    }

    companion object {
        /** Set when the app starts. */
        @Volatile
        var host: Host? = null
    }
}
