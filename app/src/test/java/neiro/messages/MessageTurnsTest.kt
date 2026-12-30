package neiro.messages

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class MessageTurnsTest {
    private val byAndroid = mutableListOf<String>()
    private val closing = mutableSetOf<String>()

    /** The page and the message on it. */
    private var seen: Pair<String, String>? = null

    private val screen = object : MessageScreen<String> {
        override fun show(page: String, said: Said?): Boolean {
            seen = null
            if (said == null) return true
            if (page in closing) return false
            seen = page to said.text
            return true
        }

        override fun clear() {
            seen = null
        }
    }

    private fun TestScope.turns() = MessageTurns(backgroundScope, screen) { testScheduler.currentTime }

    private fun MessageTurns<String>.say(text: String, of: Any = Any()) =
        say(Said(of, text, 2_000) { byAndroid += text })

    private fun TestScope.after(millis: Long) {
        advanceTimeBy(millis)
        runCurrent()
    }

    private fun TestScope.onLibrary() = turns().apply {
        becomesVisible()
        coming()
        arrived("library")
    }

    @Test
    fun `without a window it is Android's at once`() = runTest {
        turns().say("Saved")
        byAndroid shouldContainExactly listOf("Saved")
    }

    @Test
    fun `several come one after another, each for its time`() = runTest {
        val turns = onLibrary()
        turns.say("One")
        turns.say("Two")
        after(1_999)
        seen shouldBe ("library" to "One")
        after(1)
        seen shouldBe ("library" to "Two")
        after(2_000)
        seen shouldBe null
        byAndroid.shouldBeEmpty()
    }

    @Test
    fun `the same again stays longer and doesn't line up`() = runTest {
        val turns = onLibrary()
        turns.say("Copied")
        after(1_500)
        turns.say("Copied")
        after(1_500)
        seen shouldBe ("library" to "Copied")
        after(500)
        seen shouldBe null
    }

    @Test
    fun `one raised just before the page changes shows on the next`() = runTest {
        val turns = onLibrary()
        turns.say("Not found")
        after(100)
        turns.left()
        turns.coming()
        // A page that takes long to build
        after(5_000)
        turns.arrived("reader")
        seen shouldBe ("reader" to "Not found")
        after(1_900)
        seen shouldBe null
        byAndroid.shouldBeEmpty()
    }

    @Test
    fun `one that was read stays behind`() = runTest {
        val turns = onLibrary()
        turns.say("Saved")
        turns.say("Next")
        after(1_500)
        turns.left()
        turns.coming()
        turns.arrived("reader")
        seen shouldBe ("reader" to "Next")
        byAndroid.shouldBeEmpty()
    }

    @Test
    fun `under another app's window it is Android's`() = runTest {
        val turns = onLibrary()
        turns.left()
        turns.say("Saved")
        after(999)
        byAndroid.shouldBeEmpty()
        after(1)
        byAndroid shouldContainExactly listOf("Saved")
    }

    @Test
    fun `leaving the app leaves what wasn't seen to Android`() = runTest {
        val turns = onLibrary()
        turns.say("One")
        turns.say("Two")
        turns.left()
        turns.gone()
        byAndroid shouldContainExactly listOf("Two")
        seen shouldBe null
        after(5_000)
        byAndroid shouldContainExactly listOf("Two")
    }

    @Test
    fun `a page that closes keeps nothing`() = runTest {
        val turns = onLibrary()
        turns.coming()
        turns.arrived("login")
        closing += "login"
        turns.say("Failed")
        seen shouldBe null
        turns.left()
        turns.coming()
        turns.arrived("settings")
        seen shouldBe ("settings" to "Failed")
    }

    @Test
    fun `the same page again goes on with it`() = runTest {
        val turns = onLibrary()
        turns.say("Saved")
        turns.left()
        turns.coming()
        turns.arrived("library")
        seen shouldBe ("library" to "Saved")
    }

    @Test
    fun `a cancelled one goes, wherever it is`() = runTest {
        val turns = onLibrary()
        val (first, second) = Any() to Any()
        turns.say("On", first)
        turns.say("Off", second)
        turns.say("Saved")
        turns.cancel(second)
        turns.cancel(first)
        seen shouldBe ("library" to "Saved")
        turns.left()
        turns.cancel(first)
        after(1_000)
        byAndroid.shouldBeEmpty()
    }

    @Test
    fun `what is said in place of another shows at once`() = runTest {
        val turns = onLibrary()
        val updating = Any()
        turns.say("Updating library", updating)
        after(100)
        turns.cancel(updating)
        turns.say("Nothing to update")
        seen shouldBe ("library" to "Nothing to update")
        after(2_000)
        seen shouldBe null
        byAndroid.shouldBeEmpty()
    }
}
