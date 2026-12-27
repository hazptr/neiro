package neiro.library

import androidx.fragment.app.FragmentActivity
import dev.icerock.moko.resources.StringResource
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.domain.category.model.Category
import tachiyomi.domain.library.model.LibrarySort

class ViewUnlockerTest {

    private val hidden = LockState(locks = mapOf(1L to ViewLock.Hidden))
    private val shown = hidden.copy(unlocked = setOf(1L))
    private val all = LibraryViews.all(LibrarySort.default)

    @AfterEach
    fun tearDown() = unmockkAll()

    /** Whether [hold] asked for the device's lock, which is [passed] or not, and whether what it holds opened. */
    private fun held(
        state: LockState,
        passed: Boolean = false,
        hold: ViewUnlocker.(opens: () -> Unit) -> Unit,
    ): Pair<Boolean, Boolean> {
        mockkStatic("tachiyomi.core.common.i18n.LocalizeKt")
        val activity = mockk<FragmentActivity>()
        every { activity.stringResource(any<StringResource>()) } returns ""
        val locks = mockk<ViewLocks>()
        every { locks.current } returns state
        coEvery { locks.reveal(any(), any()) } returns passed
        var opened = false
        runBlocking { ViewUnlocker(this, activity, locks).hold { opened = true } }
        val asked = runCatching { coVerify(exactly = 1) { locks.reveal(any(), any()) } }.isSuccess
        return asked to opened
    }

    @Test
    fun `holding All asks for the lock while something is hidden, and opens its menu otherwise`() {
        held(hidden, passed = true) { hold(all, "All", it) } shouldBe (true to false)
        held(hidden, passed = false) { hold(all, "All", it) } shouldBe (true to true)
        held(shown) { hold(all, "All", it) } shouldBe (false to true)
        held(LockState()) { hold(all, "All", it) } shouldBe (false to true)
    }

    @Test
    fun `holding Library goes straight to the lock only with one view and something hidden`() {
        held(hidden, passed = true) { holdLibrary({ 1 }, it) } shouldBe (true to false)
        held(hidden, passed = false) { holdLibrary({ 1 }, it) } shouldBe (true to true)
        held(hidden) { holdLibrary({ 2 }, it) } shouldBe (false to true)
        held(shown) { holdLibrary({ 1 }, it) } shouldBe (false to true)
        held(LockState()) { holdLibrary({ 1 }, it) } shouldBe (false to true)
    }

    @Test
    fun `the views listed are All alone, or each with its subviews`() {
        val parent = Category(1, "A", 1, 0)
        val child = Category(2, "B", 2, 0)
        LibraryViews.listed(emptyList()).map { it.id } shouldBe listOf(LibraryViews.ALL_ID)
        LibraryViews.listed(listOf(ViewNode(parent, listOf(child)))) shouldBe listOf(parent, child)
    }
}
