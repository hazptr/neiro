package neiro.migrators

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class MigratorPlanTest {

    private val target = 100L

    @Test
    fun `offers the target and its old sources but not other extensions'`() {
        offeredSources(target, setOf(1, 2, 3), ownIds = setOf(target, 3), otherIds = setOf(2, 3)) shouldBe
            setOf(target, 1, 3)
    }

    @Test
    fun `refuses a target outside the extension`() {
        offeredSources(5, setOf(1), ownIds = setOf(target), otherIds = emptySet()) shouldBe null
    }

    @Test
    fun `offers entries below the version, in order`() {
        val entries = listOf(
            OfferCandidate(1, target),
            OfferCandidate(2, 7),
            OfferCandidate(3, target),
            OfferCandidate(4, 1),
        )
        val versions = mapOf(1L to 2, 3L to 1)
        entriesToOffer(entries, { it }, setOf(target, 1), versions, version = 2).map { it.mangaId } shouldBe
            listOf(3L, 4L)
        entriesToOffer(entries, { it }, setOf(target, 1), versions, version = 3).map { it.mangaId } shouldBe
            listOf(1L, 3L, 4L)
    }

    @Test
    fun `leaves entries resolved to null`() {
        val plan = planMigration(target, listOf(Resolved(1, 9, "/a", null)), occupant = { null })
        plan shouldBe MigrationPlan(emptyList(), emptySet())
    }

    @Test
    fun `moves an entry to a free url`() {
        val plan = planMigration(target, listOf(Resolved(1, 9, "/a", "/b")), occupant = { null })
        plan.groups shouldBe listOf(MergeGroup("/b", 1, moved = true, members = emptyList(), detailsFrom = 1))
    }

    @Test
    fun `updates an entry already in shape in place`() {
        val plan = planMigration(
            target,
            listOf(Resolved(1, target, "/a", "/a")),
            occupant = { if (it == "/a") 1L else null },
        )
        plan.groups shouldBe listOf(MergeGroup("/a", 1, moved = false, members = emptyList(), detailsFrom = 1))
    }

    @Test
    fun `merges entries resolving to the same url into the first`() {
        val plan = planMigration(
            target,
            listOf(Resolved(1, 9, "/en", "/x"), Resolved(2, 8, "/es", "/y"), Resolved(3, 7, "/fr", "/x")),
            occupant = { null },
        )
        plan.groups shouldBe listOf(
            MergeGroup("/x", 1, moved = true, members = listOf(3), detailsFrom = 1),
            MergeGroup("/y", 2, moved = true, members = emptyList(), detailsFrom = 2),
        )
    }

    @Test
    fun `merges into the row already at the url`() {
        val plan = planMigration(
            target,
            listOf(Resolved(1, 9, "/en", "/x"), Resolved(2, 8, "/es", "/x")),
            occupant = { if (it == "/x") 50L else null },
        )
        plan.groups shouldBe listOf(MergeGroup("/x", 50, moved = false, members = listOf(1, 2), detailsFrom = 1))
    }

    @Test
    fun `an offered entry at the url keeps it and takes its own details`() {
        val plan = planMigration(
            target,
            listOf(Resolved(1, 9, "/en", "/x"), Resolved(2, target, "/x", "/x")),
            occupant = { if (it == "/x") 2L else null },
        )
        plan.groups shouldBe listOf(MergeGroup("/x", 2, moved = false, members = listOf(1), detailsFrom = 2))
    }

    @Test
    fun `an entry left as it is keeps its url for others to merge into`() {
        val plan = planMigration(
            target,
            listOf(Resolved(1, 9, "/en", "/x"), Resolved(2, target, "/x", null)),
            occupant = { if (it == "/x") 2L else null },
        )
        plan.groups shouldBe listOf(MergeGroup("/x", 2, moved = false, members = listOf(1), detailsFrom = 1))
    }

    @Test
    fun `follows an entry moving away from the url`() {
        val plan = planMigration(
            target,
            listOf(Resolved(1, target, "/old", "/new"), Resolved(2, 9, "/en", "/old")),
            occupant = { if (it == "/old") 1L else null },
        )
        plan.groups shouldBe listOf(
            MergeGroup("/new", 1, moved = true, members = emptyList(), detailsFrom = 1),
            MergeGroup("/old", 2, moved = true, members = emptyList(), detailsFrom = 2),
        )
        plan.deferred shouldBe emptySet()
    }

    @Test
    fun `swaps urls`() {
        val plan = planMigration(
            target,
            listOf(Resolved(1, target, "/a", "/b"), Resolved(2, target, "/b", "/a")),
            occupant = { mapOf("/a" to 1L, "/b" to 2L)[it] },
        )
        plan.groups shouldBe listOf(
            MergeGroup("/b", 1, moved = true, members = emptyList(), detailsFrom = 1),
            MergeGroup("/a", 2, moved = true, members = emptyList(), detailsFrom = 2),
        )
    }

    @Test
    fun `defers entries whose url is held by an entry merged elsewhere`() {
        // 1 sits at /a and merges into 3's row at /x; 2 wants /a, which 1's row still holds
        val plan = planMigration(
            target,
            listOf(Resolved(1, target, "/a", "/x"), Resolved(2, 9, "/en", "/a")),
            occupant = { mapOf("/a" to 1L, "/x" to 3L)[it] },
        )
        plan.groups shouldBe listOf(MergeGroup("/x", 3, moved = false, members = listOf(1), detailsFrom = 1))
        plan.deferred shouldBe setOf(2L)
    }

    @Test
    fun `defers a cycle that doesn't free its urls`() {
        // 3 and 1 want /b, held by 2; 2 wants /a, held by 1, which merges into 3 instead of moving away
        val plan = planMigration(
            target,
            listOf(Resolved(3, 9, "/c", "/b"), Resolved(2, target, "/b", "/a"), Resolved(1, target, "/a", "/b")),
            occupant = { mapOf("/a" to 1L, "/b" to 2L)[it] },
        )
        plan.groups shouldBe emptyList()
        plan.deferred shouldBe setOf(1L, 2L, 3L)
    }

    private fun chapter(
        id: Long,
        url: String,
        number: Double,
        read: Boolean = false,
        bookmark: Boolean = false,
        page: Int = 0,
    ) = ChapterState(id, url, number, read, bookmark, page)

    @Test
    fun `carries read state by url, then by number`() {
        val keeper = listOf(
            chapter(1, "/c1", 1.0),
            chapter(2, "/c2", 2.0),
            chapter(3, "/c3", 3.0),
            chapter(4, "/extra", -1.0),
            chapter(5, "/c5", 5.0, read = true),
        )
        val sameSource = listOf(chapter(11, "/c1", 1.0, read = true), chapter(12, "/c2-old", 2.0, bookmark = true))
        val otherSource = listOf(chapter(21, "/es/3", 3.0, page = 7), chapter(22, "/es/x", -1.0, read = true))
        mergeChapterStates(keeper, listOf(sameSource, otherSource)) shouldBe listOf(
            ChapterChange(1, read = true, bookmark = false, lastPageRead = 0),
            ChapterChange(2, read = false, bookmark = true, lastPageRead = 0),
            ChapterChange(3, read = false, bookmark = false, lastPageRead = 7),
        )
    }

    @Test
    fun `a url match wins over the number in the same entry`() {
        val keeper = listOf(chapter(1, "/c1", 1.0))
        val member = listOf(chapter(11, "/c1", 1.0), chapter(12, "/c1-v2", 1.0, read = true))
        mergeChapterStates(keeper, listOf(member)) shouldBe emptyList()
    }
}
