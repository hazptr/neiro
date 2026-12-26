package neiro.filters

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class UndeleteTest {

    private val deleted = SavedSearch(
        id = 7L,
        sourceId = 1L,
        name = "Romance",
        query = "magic",
        filters = listOf(SavedFilter.CheckBox(listOf("Completed"), value = true)),
        isDefault = true,
        hidden = true,
        sortOrder = 3,
    )

    private val alternative = { attempt: Int ->
        if (attempt ==
            1
        ) {
            "Romance (restored)"
        } else {
            "Romance (restored $attempt)"
        }
    }

    @Test
    fun `a deleted saved search comes back as it was`() {
        deleted.undeleted(takenNames = listOf("Action"), hasDefault = false, alternativeName = alternative) shouldBe
            deleted
    }

    @Test
    fun `it is no longer the default when another became one`() {
        deleted.undeleted(emptyList(), hasDefault = true, alternativeName = alternative) shouldBe
            deleted.copy(isDefault = false)
    }

    @Test
    fun `a name taken meanwhile gets the first free alternative, whatever the case of its ASCII letters`() {
        deleted.undeleted(listOf("ROMANCE"), hasDefault = false, alternativeName = alternative).name shouldBe
            "Romance (restored)"
        deleted.undeleted(listOf("romance", "Romance (Restored)"), hasDefault = false, alternativeName = alternative)
            .name shouldBe "Romance (restored 2)"
    }
}
