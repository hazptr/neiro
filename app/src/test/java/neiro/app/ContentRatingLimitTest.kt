package neiro.app

import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.core.common.preference.InMemoryPreferenceStore.InMemoryPreference
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.domain.manga.model.ContentRating

class ContentRatingLimitTest {

    private fun mihon() = InMemoryPreference<ContentRating>("max_content_rating", null, ContentRating.Teen)

    @Test
    fun `Neiro's limit replaces Mihon's once`() {
        val neiro = InMemoryPreference("pref_neiro_content_rating_limit", "Mature", "")
        val store =
            mockk<PreferenceStore> { every { getString("pref_neiro_content_rating_limit", any()) } returns neiro }
        val max = mihon()
        NeiroStartup.carryContentRatingLimit(store, max)
        max.get() shouldBe ContentRating.Mature
        neiro.isSet() shouldBe false
        // Carried: nothing left to carry next time
        max.set(ContentRating.Everyone)
        NeiroStartup.carryContentRatingLimit(store, max)
        max.get() shouldBe ContentRating.Everyone
    }

    @Test
    fun `without a Neiro limit Mihon's stays`() {
        val max = mihon()
        NeiroStartup.carryContentRatingLimit(InMemoryPreferenceStore(), max)
        max.isSet() shouldBe false
        max.get() shouldBe ContentRating.Teen
    }

    @Test
    fun `an unreadable Neiro limit is dropped`() {
        val neiro = mockk<Preference<String>>(relaxed = true) {
            every { isSet() } returns true
            every { get() } returns "Suggestive"
        }
        val store =
            mockk<PreferenceStore> { every { getString("pref_neiro_content_rating_limit", any()) } returns neiro }
        val max = mihon()
        NeiroStartup.carryContentRatingLimit(store, max)
        max.isSet() shouldBe false
        verify { neiro.delete() }
    }
}
