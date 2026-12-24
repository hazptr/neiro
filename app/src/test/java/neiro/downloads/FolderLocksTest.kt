package neiro.downloads

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Test

class FolderLocksTest {

    private val locks = FolderLocks()
    private val a = FolderKey("Src", "A")
    private val b = FolderKey("Src", "B")

    @Test
    fun `other series don't wait, the same series does, a whole source waits for all of it`() = runBlocking<Unit> {
        val release = CompletableDeferred<Unit>()
        val order = mutableListOf<String>()
        val holder = launch {
            locks.withFolders(listOf(a)) {
                order += "a"
                release.await()
            }
        }
        yield()
        locks.withFolders(listOf(b)) { order += "b" }
        val sameSeries = launch { locks.withFolders(listOf(FolderKey("src", "a"))) { order += "a again" } }
        val wholeSource = launch { locks.withFolders(listOf(FolderKey("Src", null))) { order += "source" } }
        yield()
        order shouldBe listOf("a", "b")
        release.complete(Unit)
        holder.join()
        sameSeries.join()
        wholeSource.join()
        order shouldBe listOf("a", "b", "a again", "source")
    }

    @Test
    fun `waiters are served in order, a later one never overtakes one it conflicts with`() = runBlocking<Unit> {
        val release = CompletableDeferred<Unit>()
        val order = mutableListOf<String>()
        val holder = launch { locks.withFolders(listOf(a)) { release.await() } }
        yield()
        // Wants a and b: waits for a; then one wanting b only must not go first
        val both = launch { locks.withFolders(listOf(a, b)) { order += "a+b" } }
        yield()
        val onlyB = launch { locks.withFolders(listOf(b)) { order += "b" } }
        yield()
        order shouldBe emptyList()
        release.complete(Unit)
        listOf(holder, both, onlyB).forEach { it.join() }
        order shouldBe listOf("a+b", "b")
    }

    @Test
    fun `a cancelled wait gives way`() = runBlocking<Unit> {
        val release = CompletableDeferred<Unit>()
        val holder = launch { locks.withFolders(listOf(a)) { release.await() } }
        yield()
        val waiter = launch { locks.withFolders(listOf(a)) { error("never") } }
        yield()
        waiter.cancel()
        waiter.join()
        release.complete(Unit)
        holder.join()
        val after = async { locks.withFolders(listOf(a)) { "free" } }
        after.await() shouldBe "free"
        locks.isHeld(listOf(a)) shouldBe false
    }

    @Test
    fun `a try runs only while nobody holds or waits for the folder`() = runBlocking<Unit> {
        val release = CompletableDeferred<Unit>()
        val holder = launch { locks.withFolders(listOf(a)) { release.await() } }
        yield()
        locks.tryWithFolders(listOf(FolderKey("src", "a"))) { "ran" } shouldBe null
        locks.tryWithFolders(listOf(b)) { "ran" } shouldBe "ran"
        release.complete(Unit)
        holder.join()
        locks.tryWithFolders(listOf(a)) { "ran" } shouldBe "ran"
        // Held by a try: a waiter gets it after
        val entered = CompletableDeferred<Unit>()
        val leave = CompletableDeferred<Unit>()
        val tryHolder = launch {
            locks.tryWithFolders(listOf(a)) {
                entered.complete(Unit)
                leave.await()
            }
        }
        entered.await()
        val waiter = async { locks.withFolders(listOf(a)) { "after" } }
        yield()
        waiter.isCompleted shouldBe false
        leave.complete(Unit)
        tryHolder.join()
        waiter.await() shouldBe "after"
    }
}
