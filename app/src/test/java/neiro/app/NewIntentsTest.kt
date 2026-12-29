package neiro.app

import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.core.util.Consumer
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Test

class NewIntentsTest {
    private val listeners = ArrayList<Consumer<Intent>>()
    private val opened = mockk<Intent>()
    private val tapped = mockk<Intent>()
    private val activity = mockk<ComponentActivity> {
        every { intent } returns opened
        every { addOnNewIntentListener(any()) } answers { listeners += firstArg<Consumer<Intent>>() }
        every { removeOnNewIntentListener(any()) } answers { listeners -= firstArg<Consumer<Intent>>() }
    }
    private val taken = ArrayList<Intent>()

    private fun tap(intent: Intent) = listeners.toList().forEach { it.accept(intent) }

    @Test
    fun `an intent that comes before the pages do is taken once they are there`() {
        val intents = NewIntents(activity)
        tap(tapped)
        intents.missed() shouldBe tapped
        val _ = intents.follow(isLaunch = false) { taken += it }
        // The one the activity was first opened with comes back with it, and was taken then
        taken shouldBe listOf(tapped)
    }

    @Test
    fun `it takes what the app is started with and each one after`() {
        val stop = NewIntents(activity).follow(isLaunch = true) { taken += it }
        taken shouldBe listOf(opened)
        tap(tapped)
        taken shouldBe listOf(opened, tapped)
        stop()
        tap(tapped)
        taken.size shouldBe 2
    }
}
