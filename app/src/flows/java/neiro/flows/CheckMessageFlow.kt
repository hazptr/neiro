package neiro.flows

import android.webkit.WebView
import eu.kanade.tachiyomi.network.interceptor.CloudflareChallenge
import mihon.app.di.appGraph
import neiro.network.AsksUser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.robolectric.RuntimeEnvironment
import kotlin.time.Duration.Companion.seconds

/**
 * Sites that covers come from have checks. One message says so, also while the cover that waits for it changes. Verify
 * goes through them, one turned down leaves the others, and the message's X ends all.
 */
class CheckMessageFlow : Flow() {
    override val comics = listOf(Comic("Emma", 101, 201))

    override fun fill(home: Home) {
        home.isSetUp()
        home.library(comics)
    }

    private val app get() = RuntimeEnvironment.getApplication()
    private val queue get() = app.appGraph.cloudflareChallengeQueue
    private val ended = ArrayList<String>()

    private fun ask(host: String): CloudflareChallenge {
        lateinit var check: CloudflareChallenge
        check = CloudflareChallenge(host, WebView(app), asker) {
            ended += host
            queue.remove(check)
        }
        queue.start(check)
        assertTrue(host, queue.add(check))
        return check
    }

    override val parts = listOf<Phone.() -> Unit>({
        see("Library")
        clock.pass(1.seconds)
        val first = ask("a.example")
        see("a.example needs a check")

        // The cover it was for scrolls away, and the next one comes in
        queue.remove(first)
        clock.pass(3.seconds)
        see("a.example needs a check")
        tap("Verify")
        val next = ask("a.example")
        see("Full screen")
        queue.answered(next)
        seeNo("Full screen")
        assertTrue("$this", !says("needs a check"))

        // Nobody needs it any more
        val last = ask("a.example")
        see("a.example needs a check")
        queue.remove(last)
        clock.pass(6.seconds)
        assertTrue("$this", !says("needs a check"))

        listOf("a.example", "b.example", "c.example").forEach { val _ = ask(it) }
        see("3 sites need a check")
        tap("Verify")
        see("a.example")
        tap("Cancel")
        see("b.example")
        assertEquals(listOf("a.example"), ended)
        queue.answered(queue.challenges.value.first())
        see("c.example")
        tap("Cancel")
        seeNo("Full screen")
        assertTrue("$this", !says("needs a check"))

        ended.clear()
        listOf("d.example", "e.example").forEach { val _ = ask(it) }
        see("2 sites need a check")
        tap("Close")
        seeNo("2 sites need a check")
        assertEquals(listOf("d.example", "e.example"), ended)
    })

    private companion object {
        val asker = AsksUser(isInBackground = true)
    }
}
