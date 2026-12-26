package neiro.home

import eu.kanade.tachiyomi.ui.home.DownloadsRoute
import eu.kanade.tachiyomi.ui.home.HomeRoute
import eu.kanade.tachiyomi.ui.home.TopLevelRoute.Browse
import eu.kanade.tachiyomi.ui.home.TopLevelRoute.History
import eu.kanade.tachiyomi.ui.home.TopLevelRoute.Library
import eu.kanade.tachiyomi.ui.home.TopLevelRoute.More
import eu.kanade.tachiyomi.ui.home.TopLevelRoute.Updates
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class HomeTabsTest {

    private val four = listOf(HomeRoute, Library, Browse, More)

    @Test
    fun `without a saved bar there are four places`() {
        HomeTabs.parse("") shouldBe four
        HomeTabs.save(four) shouldBe ""
    }

    @Test
    fun `a bar comes back as it was saved`() {
        val bar = listOf(Browse, Updates, DownloadsRoute, More, HomeRoute)
        HomeTabs.parse(HomeTabs.save(bar)) shouldBe bar
    }

    @Test
    fun `unknown and repeated ids are left out, More never`() {
        HomeTabs.parse(" library, gone,library,,browse") shouldBe listOf(Library, Browse, More)
        HomeTabs.parse("gone") shouldBe four
    }

    @Test
    fun `Home shows the lists that aren't tabs`() {
        HomeTabs.words(four) shouldBe listOf(HomeRoute, Updates, History)
        HomeTabs.words(four + Updates) shouldBe listOf(HomeRoute, History)
        HomeTabs.words(four + Updates + History) shouldBe listOf(HomeRoute)
    }

    @Test
    fun `a list belongs to Home until it's a tab`() {
        HomeTabs.placeOf(Updates, four) shouldBe HomeRoute
        HomeTabs.placeOf(Updates, four + Updates) shouldBe Updates
        HomeTabs.placeOf(Library, four) shouldBe Library
    }

    @Test
    fun `the app opens on a place in the bar`() {
        HomeTabs.start(OpensOn.READING, four) shouldBe HomeRoute
        HomeTabs.start(OpensOn.NEW, four) shouldBe Updates
        HomeTabs.start(OpensOn.NEW, listOf(Library, Updates, More)) shouldBe Updates
        HomeTabs.start(OpensOn.NEW, listOf(Library, More)) shouldBe Library
        HomeTabs.start(OpensOn.BROWSE, listOf(HomeRoute, Library, More)) shouldBe HomeRoute
    }

    @Test
    fun `hidden places stay hidden and the order is kept`() {
        HomeTabs.carryOver("", setOf("browse", "history")) shouldBe
            (listOf(HomeRoute, Library, More) to OpensOn.READING)
        HomeTabs.carryOver("library,more,history,browse,updates", emptySet()) shouldBe
            (listOf(HomeRoute, Library, More, Browse) to OpensOn.READING)
    }

    @Test
    fun `a bar that started with another tab still opens on it`() {
        HomeTabs.carryOver("browse,library,updates,history,more", emptySet()) shouldBe
            (listOf(HomeRoute, Browse, Library, More) to OpensOn.BROWSE)
        HomeTabs.carryOver("updates,library,history,browse,more", emptySet()).second shouldBe OpensOn.NEW
        HomeTabs.carryOver("", setOf("library")).second shouldBe OpensOn.NEW
        HomeTabs.carryOver("library,home,updates,history,browse,more", emptySet()).second shouldBe OpensOn.LIBRARY
        HomeTabs.carryOver("home,library", emptySet()).second shouldBe OpensOn.READING
    }

    @Test
    fun `the old bar is kept as it was`() {
        fun old(order: String, vararg hidden: String) = HomeTabs.oldBar(order, hidden.toSet())
        old("") shouldBe listOf(Library, Updates, History, Browse, More)
        old("more,browse,history,updates,library") shouldBe listOf(More, Browse, History, Updates, Library)
        old("history,library,updates,browse,more", "updates", "browse") shouldBe listOf(History, Library, More)
        // More holds Settings, and what an order doesn't know comes after it
        old("updates,library", "library", "more") shouldBe listOf(Updates, History, Browse, More)
        OpensOn.first(old("browse,library,updates,history,more")) shouldBe OpensOn.BROWSE
        val history = old("history,library,updates,browse,more")
        HomeTabs.start(OpensOn.first(history), history) shouldBe History
    }

    @Test
    fun `updates and history go in the bar after the library, and out again`() {
        val six = listOf(HomeRoute, Library, Updates, History, Browse, More)
        HomeTabs.withLists(four, inBar = true) shouldBe six
        HomeTabs.withLists(six, inBar = false) shouldBe four
        HomeTabs.withLists(listOf(HomeRoute, More), inBar = true) shouldBe listOf(HomeRoute, Updates, History, More)
        HomeTabs.withLists(listOf(Browse, Library, History, More), inBar = true) shouldBe
            listOf(Browse, Library, Updates, History, More)
    }
}
