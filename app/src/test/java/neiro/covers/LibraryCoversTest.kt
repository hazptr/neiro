package neiro.covers

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.Manga

class LibraryCoversTest {

    private fun series(id: Long, source: Long, cover: String? = "https://example.org/$id.jpg") =
        Manga.create().copy(id = id, source = source, thumbnailUrl = cover)

    private fun toLoad(vararg library: Manga, sources: Set<Long>? = null, stored: Set<Long> = emptySet()) =
        coversToLoad(library.toList(), sources) { it.id in stored }.map { group -> group.map { it.id } }

    @Test
    fun `covers go by source, the most first`() {
        toLoad(series(1, 10), series(2, 20), series(3, 20)) shouldBe listOf(listOf(2L, 3L), listOf(1L))
    }

    @Test
    fun `stored ones are left out, and a source with nothing else`() {
        toLoad(series(1, 10), series(2, 20), series(3, 20), stored = setOf(1, 2)) shouldBe listOf(listOf(3L))
    }

    @Test
    fun `only covers on the web are loaded, each address once`() {
        toLoad(
            series(1, 10, null),
            series(2, 10, ""),
            series(3, 0, "content://covers/3"),
            series(4, 0, "/storage/cover.jpg"),
            series(5, 10, "HTTPS://example.org/a.jpg"),
            series(6, 10, "https://example.org/b.jpg"),
            series(7, 20, "https://example.org/b.jpg"),
        ) shouldBe listOf(listOf(5L, 6L))
    }

    @Test
    fun `new sources ask for theirs only`() {
        toLoad(series(1, 10), series(2, 20), sources = setOf(20, 30)) shouldBe listOf(listOf(2L))
    }

    @Test
    fun `a few at a time in each group, several groups at once`() = runTest {
        val running = mutableMapOf<Int, Int>()
        val most = mutableMapOf<Int, Int>()
        val done = mutableListOf<Pair<Int, Int>>()
        val groups = List(4) { group -> List(6) { group to it } }
        loadInGroups(groups, groupsAtOnce = 2, perGroup = 2) { item ->
            running.merge(item.first, 1, Int::plus)
            most.merge(item.first, running.getValue(item.first), ::maxOf)
            delay(100)
            running.merge(item.first, -1, Int::plus)
            done += item
            true
        }
        most.values.toSet() shouldBe setOf(2)
        done shouldContainExactlyInAnyOrder groups.flatten()
        // Four groups of 300 ms, two at once
        currentTime shouldBe 600
    }

    @Test
    fun `a hanging group doesn't hold up another`() = runTest {
        val done = mutableListOf<Int>()
        val others = CompletableDeferred<Unit>()
        val job = launch {
            loadInGroups(listOf(listOf(-1, -2), listOf(1, 2, 3))) {
                if (it < 0) awaitCancellation()
                done += it
                if (done.size == 3) others.complete(Unit)
                true
            }
        }
        others.await()
        job.cancel()
        done shouldContainExactlyInAnyOrder listOf(1, 2, 3)
    }

    @Test
    fun `a group is left after failures in a row`() = runTest {
        val asked = mutableListOf<Int>()
        loadInGroups(listOf(List(50) { it }), perGroup = 1, giveUpAfter = 5) {
            asked += it
            it == 3
        }
        asked shouldBe (0..8).toList()
    }

    @Test
    fun `failures between others change nothing`() = runTest {
        val asked = mutableListOf<Int>()
        loadInGroups(listOf(List(40) { it })) {
            asked += it
            it % 3 == 0
        }
        asked shouldContainExactlyInAnyOrder (0..39).toList()
    }

    @Test
    fun `nothing to load`() = runTest {
        val asked = mutableListOf<Int>()
        loadInGroups(emptyList<List<Int>>()) { asked.add(it) }
        asked.shouldBeEmpty()
    }
}
