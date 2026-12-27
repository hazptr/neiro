package neiro.updates

import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.ui.updates.UpdatesItem
import eu.kanade.tachiyomi.ui.updates.UpdatesViewModel
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import neiro.scroll.updateDays
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.domain.updates.model.UpdatesWithRelations
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class UpdateGroupingTest {

    private val noon = Instant.fromEpochMilliseconds(1_797_940_800_000)

    private fun item(chapter: Long, manga: Long, minutesAgo: Int, read: Boolean = false) = UpdatesItem(
        update = mockk<UpdatesWithRelations> {
            every { chapterId } returns chapter
            every { mangaId } returns manga
            every { dateFetch } returns noon - minutesAgo.minutes
            every { this@mockk.read } returns read
        },
        downloadStateProvider = { Download.State.NOT_DOWNLOADED },
        downloadProgressProvider = { 0 },
    )

    private val day = 1.days.inWholeMinutes.toInt()

    /** Two series mixed on one day, one of them the day before too. */
    private val items = listOf(
        item(1, manga = 10, minutesAgo = 0, read = true),
        item(2, manga = 20, minutesAgo = 1),
        item(3, manga = 10, minutesAgo = 2),
        item(4, manga = 10, minutesAgo = day),
    )

    private fun chapters(days: List<UpdateDay>) =
        days.map { day -> day.cards.map { card -> card.items.map { it.update.chapterId } } }

    @Test
    fun `a series' chapters of one day share a card, where its newest is`() {
        val days = UpdateDay.of(items, bySeries = true)
        chapters(days) shouldBe listOf(listOf(listOf(1L, 3L), listOf(2L)), listOf(listOf(4L)))
        days.first().cards.map { it.unread } shouldBe listOf(true, true)
        days.flatMap { it.cards }.map { it.key }.distinct().size shouldBe 3
    }

    @Test
    fun `without grouping each chapter has its card, in Mihon's order`() {
        chapters(UpdateDay.of(items, bySeries = false)) shouldBe
            listOf(listOf(listOf(1L), listOf(2L), listOf(3L)), listOf(listOf(4L)))
    }

    @Test
    fun `the scroller says the day of every row, a card's chapters too`() {
        for (bySeries in listOf(true, false)) {
            val (today, before) = UpdateDay.of(items, bySeries)
            val said = updateDays(listOf(today, before))
            said["day-${today.date}"] shouldBe today.date
            said[today.cards.first().key] shouldBe today.date
            said["chapter-3"] shouldBe today.date
            said["chapter-4"] shouldBe before.date
            said["chips"] shouldBe null
        }
    }

    @Test
    fun `a held card is selected whole, also between chapters selected before`() {
        val selected = mutableSetOf(100L, 200L)
        val held = mutableListOf<Long>()
        // The selection reaches over the card already: as in Mihon a held chapter then takes none in between
        val actions = UpdatesFeedActions({}, {}, { _, _ -> }) { item, _, fromLongPress ->
            selected += item.update.chapterId
            if (fromLongPress) held += item.update.chapterId
        }
        actions.selectAll((1L..5L).map { item(it, manga = 10, minutesAgo = it.toInt()) })
        selected shouldBe setOf(100L, 200L) + (1L..5L)
        held shouldBe listOf(1L)
    }

    @Test
    fun `the items a range selects from are in the order shown`() = runTest {
        val grouping = UpdateGrouping(InMemoryPreferenceStore())
        grouping.ordered(flowOf(items)).first().map { it.update.chapterId } shouldBe listOf(1L, 3L, 2L, 4L)
        grouping.bySeries.set(false)
        grouping.ordered(flowOf(items)).first().map { it.update.chapterId } shouldBe listOf(1L, 2L, 3L, 4L)
    }

    @Test
    fun `the days come with the items they are of, and again when the grouping changes`() = runTest {
        val grouping = UpdateGrouping(InMemoryPreferenceStore())
        val states = MutableStateFlow(UpdatesViewModel.State(isLoading = false, items = items))
        val seen = mutableListOf<UpdatesViewModel.State>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { grouping.byDay(states).toList(seen) }
        chapters(seen.last().days.days).first() shouldBe listOf(listOf(1L, 3L), listOf(2L))
        grouping.bySeries.set(false)
        states.value = states.value.copy(items = items.drop(1))
        seen.last().days.bySeries shouldBe false
        seen.forEach { state ->
            chapters(state.days.days).flatten().flatten().toSet() shouldBe
                state.items.map { it.update.chapterId }.toSet()
        }
    }
}
