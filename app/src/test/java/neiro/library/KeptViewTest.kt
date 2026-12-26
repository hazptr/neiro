package neiro.library

import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import neiro.category.CategoryParents
import neiro.home.HomePreferences
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.core.common.preference.InMemoryPreferenceStore.InMemoryPreference
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.domain.category.interactor.GetCategories
import tachiyomi.domain.category.model.Category
import tachiyomi.domain.library.service.LibraryPreferences

class KeptViewTest {

    /** What stays from one start of the app to the next. */
    private val store = object : PreferenceStore by InMemoryPreferenceStore() {
        private val kept = HashMap<String, Preference<Long>>()
        override fun getLong(key: String, defaultValue: Long) =
            kept.getOrPut(key) { InMemoryPreference(key, null, defaultValue) }
    }
    private val homePreferences = HomePreferences(InMemoryPreferenceStore())

    // 1 [2] 3
    private val parents = mapOf(2L to 1L)

    private fun category(id: Long) = Category(id = id, name = "c$id", order = id, flags = 0)

    private fun views(getCategories: GetCategories, lockState: LockState = LockState(emptyMap(), parents)) =
        LibraryViews(
            categoryParents = mockk<CategoryParents> { every { observe() } returns flowOf(parents) },
            getCategories = getCategories,
            db = mockk(),
            viewLocks = mockk {
                every { state } returns flowOf(lockState)
                every { current } returns lockState
            },
            libraryPreferences = LibraryPreferences(InMemoryPreferenceStore()),
            preferenceStore = store,
        )

    /** The app started anew, with the library opened; gives the view it shows. */
    private fun start(categories: List<Long> = listOf(1, 2, 3), locks: Map<Long, ViewLock> = emptyMap()) =
        runBlocking {
            val lockState = LockState(locks, parents)
            val getCategories =
                mockk<GetCategories> { every { subscribe() } returns flowOf(categories.map(::category)) }
            val views = views(getCategories, lockState)
            // Nothing is said of the view before the locks are known
            views.selected.value shouldBe LibraryViews.HOME_ID
            val built = views.of(getCategories).first()
            views.selected.value.let { lockState.isClosed(it) shouldBe false }
            val _ = views.index(0, built)
            views
        }

    @BeforeEach
    fun mock() {
        mockkObject(HomePreferences)
        every { HomePreferences.instance } returns homePreferences
    }

    @AfterEach
    fun unmock() = unmockkAll()

    @Test
    fun `the library opens on the view it was left on`() {
        start().select(3)
        start().selected.value shouldBe 3
        start().select(2)
        start().selected.value shouldBe 2
    }

    @Test
    fun `a first start is on the first view`() {
        start().selected.value shouldBe LibraryViews.ALL_ID
    }

    @Test
    fun `a view locked or hidden falls back to the first and isn't come back to`() {
        ViewLock.entries.forEach { lock ->
            start().select(3)
            start(locks = mapOf(3L to lock)).selected.value shouldBe LibraryViews.ALL_ID
            start().selected.value shouldBe LibraryViews.ALL_ID
        }
        // By its parent's lock
        start().select(2)
        start(locks = mapOf(1L to ViewLock.Locked)).selected.value shouldBe LibraryViews.ALL_ID
    }

    @Test
    fun `a deleted view falls back to the first`() {
        start().select(3)
        start(categories = listOf(1, 2)).selected.value shouldBe LibraryViews.ALL_ID
    }

    @Test
    fun `a view picked before the library knows of it stays picked`() = runBlocking<Unit> {
        val getCategories = mockk<GetCategories> { every { subscribe() } returns flowOf(listOf(category(1))) }
        val views = views(getCategories)
        val old = views.of(getCategories).first()
        views.select(4)
        views.index(0, old) shouldBe 0
        views.selected.value shouldBe 4
    }

    @Test
    fun `a view deleted while the library shows goes back to the first`() = runBlocking<Unit> {
        val stored = MutableStateFlow(listOf(1L, 2L, 3L))
        val getCategories = mockk<GetCategories> { every { subscribe() } returns stored.map { it.map(::category) } }
        val views = views(getCategories)
        val built = Channel<List<Category>>(Channel.UNLIMITED)
        val library = launch(Dispatchers.Default) { views.of(getCategories).collect(built::send) }
        val _ = views.index(0, built.receive())
        views.select(3)
        stored.value = listOf(1, 2)
        val _ = views.index(0, built.receive())
        views.selected.value shouldBe LibraryViews.ALL_ID
        library.cancel()
    }

    @Test
    fun `a view that lost its tile falls back to the first with one`() {
        LibraryViews.restored(LibraryViews.ALL_ID, setOf(LibraryViews.ALL_ID)) { false } shouldBe LibraryViews.HOME_ID
    }
}
