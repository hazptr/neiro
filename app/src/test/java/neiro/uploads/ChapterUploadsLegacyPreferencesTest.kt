package neiro.uploads

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class ChapterUploadsLegacyPreferencesTest {

    @Test
    fun `old comma and line separated settings become lists`() {
        val moves = ChapterUploadsLegacyPreferences.plan(
            mapOf(
                "pref_neiro_uploads_preferred_groups" to " Beta , alpha,, ALPHA ,Gamma ",
                "pref_neiro_uploads_blocked_groups" to "Delta, delta ,Epsilon",
                "neiro_uploads_order_1_/series/a" to "Alpha, Beta\n\nGamma\n",
                "neiro_uploads_mode_1_/series/a" to "ONE_PER_CHAPTER",
                "neiro_uploads_seeded_1_/series/a" to setOf("Delta"),
                "pref_neiro_uploads_preferred" to "[\"Old\"]",
            ),
        )
        moves.lists shouldBe mapOf(
            "pref_neiro_uploads_preferred" to listOf("Beta", "alpha", "Gamma"),
            // A title's rows were whole names, kept as they were
            "neiro_uploads_group_order_1_/series/a" to listOf("Alpha, Beta", "Gamma"),
        )
        moves.sets shouldBe mapOf("pref_neiro_uploads_blocked" to setOf("Delta", "Epsilon"))
        moves.old.toSet() shouldBe setOf(
            "pref_neiro_uploads_preferred_groups",
            "pref_neiro_uploads_blocked_groups",
            "neiro_uploads_order_1_/series/a",
        )
    }

    @Test
    fun `nothing to move once the old keys are gone`() {
        val moves = ChapterUploadsLegacyPreferences.plan(
            mapOf(
                "pref_neiro_uploads_preferred" to "[\"Alpha\"]",
                "neiro_uploads_group_order_1_/series/a" to "[\"Beta\"]",
                "pref_neiro_uploads_blocked" to setOf("Gamma"),
            ),
        )
        moves.old shouldBe emptyList()
        moves.lists shouldBe emptyMap()
        moves.sets shouldBe emptyMap()
    }

    @Test
    fun `group lists keep commas and line breaks in names`() {
        val groups = listOf("Alpha, Beta", "Gamma\nDelta", "[en] \"Quoted\"")
        GroupListFormat.decode(GroupListFormat.encode(groups)) shouldBe groups
        GroupListFormat.decode("not json") shouldBe emptyList()
        GroupListFormat.decode("") shouldBe emptyList()
    }
}
