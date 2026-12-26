package neiro.discover

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import neiro.home.HomeContent
import neiro.home.HomeSeries
import neiro.home.NotStarted
import neiro.library.SeriesKey
import neiro.series.FakeSharedPreferences
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.asMangaCover
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class TryNextTest {

    private val preferences = AndroidPreferenceStore(FakeSharedPreferences())
    private var today = 1L

    private fun manga(id: Long, title: String = "Series $id") = Manga.create().copy(id = id, title = title)
    private fun new(ids: LongRange) = ids.map { Suggestion(listOf(manga(it)), listOf(manga(900))) }
    private fun stopped(id: Long) =
        HomeSeries(
            id,
            SeriesKey(
                1,
                "/$id",
            ),
            "Series $id", manga(id).asMangaCover(), 1, 13.0, "", null, lastNumber = 12.0,
        )

    private fun home(own: LongRange) =
        HomeContent(notStarted = own.map { NotStarted(manga(it), 41) }, complete = true)

    /** The row as a newly started app reads it. */
    private fun row(new: List<Suggestion>, home: HomeContent) = runBlocking {
        val row = TryNext(MutableStateFlow(new), MutableStateFlow(home), preferences, kept = null) { today }.row
        withTimeout(10.seconds) { row.filterNotNull().first() }
    }

    private fun List<TryNextSeries>.ids() = map { it.mangaId }

    @Test
    fun `two new, one own, up to twelve`() {
        val row = row(new(101L..120L), home(1L..20L))
        row.map { it.reason is TryNextSeries.Reason.Like } shouldBe List(12) { it % 3 != 2 }
        row.ids().filter { it > 100 } shouldBe (101L..108L).toList()
    }

    @Test
    fun `whichever is left fills it up`() {
        row(new(101L..101L), home(1L..5L)).ids().let {
            it.first() shouldBe 101
            it.drop(1) shouldContainExactlyInAnyOrder (1L..5L).toList()
        }
        today++
        row(new(101L..105L), home(1L..1L)).ids() shouldBe listOf(101L, 102L, 1L, 103L, 104L, 105L)
        today++
        row(emptyList(), home(LongRange.EMPTY)).shouldBeEmpty()
    }

    @Test
    fun `each says why`() {
        val home =
            HomeContent(stopped = listOf(stopped(1)), notStarted = listOf(NotStarted(manga(2), 41)), complete = true)
        row(new(101L..101L), home).associate { it.mangaId to it.reason } shouldBe mapOf(
            101L to TryNextSeries.Reason.Like(new(101L..101L).single()),
            1L to TryNextSeries.Reason.Stopped(12.0),
            2L to TryNextSeries.Reason.NotStarted(41),
        )
    }

    @Test
    fun `stopped and not started ones take turns`() {
        val home = home(1L..12L).copy(stopped = (21L..32L).map(::stopped))
        row(emptyList(), home).map { it.reason is TryNextSeries.Reason.Stopped } shouldBe List(12) { it % 2 == 0 }
    }

    @Test
    fun `the same order all day, also after a restart`() {
        val first = row(new(101L..108L), home(1L..9L)).ids()
        // Ranked otherwise since, and one more in the library
        row(new(101L..110L).reversed(), home(1L..10L)).ids() shouldBe first
        today++
        row(new(101L..110L).reversed(), home(1L..10L)).ids() shouldNotBe first
    }

    @Test
    fun `the day's first new ones go in at once, then the order stays`() {
        val own = row(emptyList(), home(1L..20L)).ids()
        row(emptyList(), home(1L..20L)).ids() shouldBe own
        val mixed = row(new(101L..108L), home(1L..20L)).ids()
        mixed.filter { it > 100 } shouldBe (101L..108L).toList()
        mixed.filter { it < 100 } shouldBe own.take(4)
        row(new(101L..110L).reversed(), home(1L..20L)).ids() shouldBe mixed
        // Without any for a while, those that were in still have their place
        row(emptyList(), home(1L..20L)).ids().take(4) shouldBe own.take(4)
        row(new(101L..110L).reversed(), home(1L..20L)).ids() shouldBe mixed
    }

    @Test
    fun `one that comes back has its place`() {
        val new = new(101L..110L)
        val first = row(new, home(1L..9L)).ids()
        val without = row(new.drop(1), home(1L..9L)).ids()
        without.take(11) shouldBe first.drop(1)
        row(new, home(1L..9L)).ids() shouldBe first
    }

    @Test
    fun `nothing before both are read`() = runBlocking<Unit> {
        val new = MutableStateFlow<List<Suggestion>?>(null)
        val home = MutableStateFlow<HomeContent?>(HomeContent())
        val row = TryNext(new, home, preferences, kept = null) { today }.row
        withTimeoutOrNull(300.milliseconds) { row.filterNotNull().first() } shouldBe null
        new.value = new(101L..101L)
        withTimeoutOrNull(300.milliseconds) { row.filterNotNull().first() } shouldBe null
        home.value = home(1L..1L)
        withTimeout(10.seconds) { row.filterNotNull().first() }.ids() shouldBe listOf(101L, 1L)
    }
}
