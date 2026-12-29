package neiro.app

import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.util.Consumer
import eu.kanade.tachiyomi.ui.main.MainActivity

/**
 * The new intents of [activity]. When Android had ended the app it makes the activity as it was and hands it the intent
 * of a tapped notification right after, before there is a page that could listen: that one is kept.
 */
class NewIntents(private val activity: ComponentActivity) {
    private var last: Intent? = null

    init {
        activity.addOnNewIntentListener { last = it }
    }

    /** The one that came before anything could listen, for a listener that is about to. */
    fun missed(): Intent? = last

    /** Gives [take] the intent the activity was opened with, on its [launch][isLaunch], and each new one; ends with what it returns. */
    fun follow(isLaunch: Boolean, take: (Intent) -> Unit): () -> Unit {
        if (isLaunch) activity.intent?.let(take)
        missed()?.let(take)
        val listener = Consumer<Intent> { take(it) }
        activity.addOnNewIntentListener(listener)
        return { activity.removeOnNewIntentListener(listener) }
    }
}

/** Calls [take] with what the app is opened with: on a start, and into the open app. */
@Composable
fun OnIntent(take: (Intent) -> Unit) {
    val activity = LocalContext.current as? MainActivity
    // Android gives the first one again with each start that brings the pages back
    var isLaunch by rememberSaveable { mutableStateOf(true) }
    DisposableEffect(activity) {
        val stop = activity?.neiroIntents?.follow(isLaunch, take)
        isLaunch = false
        onDispose { stop?.invoke() }
    }
}
