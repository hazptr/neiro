package neiro.filters

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class FilterSheetStateTest {

    @Test
    fun `a load is busy only while the user waits for it`() = runTest {
        val state = sheetState()

        val shown = async(start = CoroutineStart.UNDISPATCHED) { state.load() }
        state.busy shouldBe true
        shown.await()
        state.busy shouldBe false

        val quiet = async(start = CoroutineStart.UNDISPATCHED) { state.load(showBusy = false) }
        state.busy shouldBe false
        quiet.await()
    }

    @Test
    fun `a source failing to build its list gives no tree and keeps the shown one`() = runTest {
        var fail = false
        val state = FilterSheetState(StandardTestDispatcher(testScheduler)) {
            if (fail) error("broken") else sourceFilters()
        }
        val tree = state.load()!!
        state.show(tree, emptyList())

        fail = true
        state.load().shouldBeNull()
        state.tree shouldBe tree
        state.busy shouldBe false
    }

    @Test
    fun `a shown tree is compared with what is shown and the selected saved filters`() = runTest {
        val state = sheetState()
        state.select(savedSearch(SavedFilter.CheckBox(listOf("Completed"), value = true)))
        val tree = state.load()!!

        state.show(tree, applied = emptyList())
        tree.isUnapplied shouldBe false
        tree.isModified shouldBe true

        (tree.nodes[2] as CheckBoxNode).set(true)
        tree.isUnapplied shouldBe true
        tree.isModified shouldBe false
    }

    @Test
    fun `selecting saved filters keeps the sheet's values and compares with them`() = runTest {
        val state = sheetState()
        val tree = state.load()!!
        state.show(tree, emptyList())
        (tree.nodes[2] as CheckBoxNode).set(true)
        state.isModified(query = null) shouldBe true

        val completed = savedSearch(SavedFilter.CheckBox(listOf("Completed"), value = true))
        state.select(completed)
        state.selected shouldBe completed
        (tree.nodes[2] as CheckBoxNode).value shouldBe true
        state.isModified(query = null) shouldBe false

        state.select(null)
        state.isModified(query = null) shouldBe true
    }

    @Test
    fun `the query counts towards being modified`() = runTest {
        val state = sheetState()
        state.show(state.load()!!, emptyList())

        state.isModified(query = null) shouldBe false
        state.isModified(query = " ") shouldBe false
        state.isModified(query = "magic") shouldBe true

        state.select(savedSearch(query = "magic"))
        state.isModified(query = "magic") shouldBe false
        state.isModified(query = null) shouldBe true
    }

    @Test
    fun `the loaded saved filters follow a rename and are dropped once deleted`() = runTest {
        val state = sheetState()
        val tree = state.load()!!
        state.show(tree, emptyList())
        val completed = savedSearch(SavedFilter.CheckBox(listOf("Completed"), value = true))
        state.select(completed)

        val renamed = completed.copy(name = "Finished")
        state.onSavedSearchesChanged(listOf(renamed))
        state.selected shouldBe renamed

        state.onSavedSearchesChanged(emptyList())
        state.selected.shouldBeNull()
        state.isModified(query = null) shouldBe false
    }

    @Test
    fun `saving into loaded filters makes the sheet unmodified`() = runTest {
        val state = sheetState()
        val tree = state.load()!!
        state.show(tree, emptyList())
        val completed = savedSearch(SavedFilter.CheckBox(listOf("Completed"), value = true))
        state.select(completed)
        (tree.nodes[2] as CheckBoxNode).set(true)
        (tree.nodes[4] as SelectNode).set(1)
        state.isModified(query = null) shouldBe true

        state.onSavedSearchesChanged(listOf(completed.copy(filters = tree.saved())))
        state.isModified(query = null) shouldBe false
    }

    @Test
    fun `a search starts from the default saved filters only when all of them fit`() = runTest {
        val state = sheetState()

        state.loadDefault(null)!!.second shouldBe false

        val (fitting, applied) = state.loadDefault(
            savedSearch(SavedFilter.CheckBox(listOf("Completed"), value = true)),
        )!!
        applied shouldBe true
        (fitting.nodes[2] as CheckBoxNode).value shouldBe true

        val partial = savedSearch(
            SavedFilter.CheckBox(listOf("Completed"), value = true),
            SavedFilter.CheckBox(listOf("Missing"), value = true),
        )
        val (fresh, partlyApplied) = state.loadDefault(partial)!!
        partlyApplied shouldBe false
        (fresh.nodes[2] as CheckBoxNode).value shouldBe false
        fresh.changed.size shouldBe 0
    }

    @Test
    fun `a new filter can be saved once anything is set, then is edited and unmodified`() = runTest {
        val state = sheetState()
        val tree = state.load()!!
        state.show(tree, emptyList())
        state.select(null)
        state.isModified(query = null) shouldBe false

        (tree.nodes[2] as CheckBoxNode).set(true)
        state.isModified(query = null) shouldBe true

        val saved = savedSearch(*tree.saved().toTypedArray())
        state.select(saved)
        state.selected shouldBe saved
        state.isModified(query = null) shouldBe false
    }

    private fun TestScope.sheetState() = FilterSheetState(StandardTestDispatcher(testScheduler)) { sourceFilters() }

    private fun savedSearch(vararg filters: SavedFilter, query: String? = null) = SavedSearch(
        id = 1L,
        sourceId = 1L,
        name = "Saved",
        query = query,
        filters = filters.toList(),
        isDefault = false,
    )
}
