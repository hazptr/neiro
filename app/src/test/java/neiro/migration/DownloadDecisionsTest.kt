package neiro.migration

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter

class DownloadDecisionsTest {

    private fun chapter(
        id: Long,
        number: Double,
        scanlator: String? = null,
        name: String = "Ch. $number",
        order: Long = id,
    ) = Chapter.create().copy(
        id = id,
        number = number.toString(),
        scanlators = listOfNotNull(scanlator),
        name = name,
        sourceOrder = order,
    )

    private fun review(
        old: List<Chapter>,
        targets: List<Chapter>,
        downloaded: Set<Long> = emptySet(),
        options: MatchOptions = MatchOptions(),
        notMoved: NotMovedAction = NotMovedAction.KEEP,
        copy: Boolean = false,
        localClashes: Map<Long, String> = emptyMap(),
        fileNames: Map<Long, List<String>> = emptyMap(),
        shared: Boolean = false,
    ) = DownloadReview(
        title = "",
        oldSourceName = "",
        targetSourceName = "",
        oldChapters = old,
        targets = targets,
        targetDownloaded = downloaded,
        options = options,
        plan = DownloadMatcher.plan(old, targets, downloaded, options),
        notMoved = notMoved,
        copy = copy,
        position = null,
        localClashes = localClashes,
        fileNames = fileNames,
        shared = shared,
    )

    private fun DownloadReview.start() = ReviewState.start(this)

    private fun DownloadReview.decide(state: ReviewState = start()) = state.decide(this)

    /** Same group 1, other group 2, unsure 3, no match 4, downloaded there 5. */
    private fun mixed(
        notMoved: NotMovedAction = NotMovedAction.KEEP,
        copy: Boolean = false,
        localClashes: Map<Long, String> = emptyMap(),
    ): DownloadReview = review(
        old = listOf(
            chapter(1, 1.0, "Alpha"),
            chapter(2, 2.0, "Alpha"),
            chapter(3, 3.0, "Alpha", name = "Part A"),
            chapter(4, 4.0, "Alpha"),
            chapter(5, 5.0, "Alpha"),
        ),
        targets = listOf(
            chapter(11, 1.0, "Alpha"),
            chapter(12, 2.0, "Beta"),
            chapter(13, 3.0, "Alpha", name = "3a"),
            chapter(14, 3.0, "Alpha", name = "3b"),
            chapter(15, 5.0, "Alpha"),
        ),
        downloaded = setOf(15),
        notMoved = notMoved,
        copy = copy,
        localClashes = localClashes,
    )

    @Test
    fun `sections and defaults never lose a download`() {
        val review = mixed()
        val state = review.start()
        state.rows.map { it.section } shouldBe listOf(
            ReviewSection.FINE,
            ReviewSection.OTHER_GROUP,
            ReviewSection.UNSURE,
            ReviewSection.NO_MATCH,
            ReviewSection.DOWNLOADED,
        )
        // Unsure goes onto the first upload; problems stay; the copy already there is kept
        state.rows.map { it.onto } shouldBe listOf(true, false, true, false, false)
        state.rows[2].target?.id shouldBe 13
        state.ontoCount shouldBe 2
        state.notMovedCount shouldBe 3
        needsReview(review.plan, review.options) shouldBe true
    }

    @Test
    fun `nothing to decide when every download matches`() {
        val review = review(listOf(chapter(1, 1.0, "Alpha")), listOf(chapter(11, 1.0, "Alpha")))
        needsReview(review.plan, review.options) shouldBe false
        val decisions = review.decide()
        decisions.moves.map { it.target?.id } shouldBe listOf(11L)
        decisions.notMovedCount shouldBe 0
    }

    @Test
    fun `any group folds other-group rows into moving`() {
        val review = review(
            listOf(chapter(1, 1.0, "Alpha")),
            listOf(chapter(11, 1.0, "Beta")),
            options = MatchOptions(allowAnyGroup = true),
        )
        review.start().rows.single().section shouldBe ReviewSection.FINE
        review.start().rows.single().onto shouldBe true
        needsReview(review.plan, review.options) shouldBe false
    }

    @Test
    fun `decisions carry the moves, replaces and the not-moved choice`() {
        val review = mixed(notMoved = NotMovedAction.DELETE)
        val state = review.start().setMoving(review, setOf(2L, 5L), true)
        val decisions = review.decide(state)
        decisions.moves.map { it.old.id to it.target?.id } shouldBe listOf(1L to 11L, 2L to 12L, 3L to 13L, 5L to 15L)
        decisions.moves.single { it.old.id == 5L }.targetDownloaded shouldBe true
        decisions.notMoved shouldBe NotMovedAction.DELETE
        decisions.notMovedCount shouldBe 1
    }

    @Test
    fun `skip all keeps every download with the old entry, whatever the not-moved choice`() {
        val review = mixed(notMoved = NotMovedAction.DELETE)
        val decisions = review.decide(review.start().skipAll(review))
        decisions.moves shouldBe emptyList()
        decisions.notMoved shouldBe NotMovedAction.KEEP
        chaptersToDelete(decisions, shared = false) shouldBe emptyList()
        decisions.notMovedCount shouldBe 5
    }

    @Test
    fun `copy mode has nothing not moved to act on`() {
        val review = mixed(notMoved = NotMovedAction.DELETE, copy = true, localClashes = mapOf(4L to "Ch4.cbz"))
        val state = review.start().withNotMoved(NotMovedAction.TO_LOCAL)
        state.localRows(review) shouldBe emptyList()
        val decisions = review.decide(state.skipAll(review))
        decisions.notMoved shouldBe NotMovedAction.KEEP
        decisions.local shouldBe emptyMap()
        decisions.moves shouldBe emptyList()
    }

    @Test
    fun `a row without a target can't move`() {
        val review = mixed()
        val state = review.start().setMoving(review, setOf(4L), true)
        state.rows.single { it.old.id == 4L }.onto shouldBe false
    }

    @Test
    fun `local clashes are only asked for downloads going to Local, keep both by default`() {
        val review = mixed(localClashes = mapOf(1L to "Ch1.cbz", 4L to "Ch4.cbz"))
        // Keep: nothing goes to Local
        review.start().localRows(review) shouldBe emptyList()
        val toLocal = review.start().withNotMoved(NotMovedAction.TO_LOCAL)
        // Chapter 1 moves to the new entry, so only 4 clashes
        toLocal.localRows(review).map { it.old.id } shouldBe listOf(4L)
        review.decide(toLocal).local shouldBe mapOf("Ch4.cbz" to LocalChoice.KEEP_BOTH)

        val skipped = toLocal.setMoving(review, setOf(1L), false).setLocal(listOf(1L), LocalChoice.KEEP_LOCAL)
        review.decide(skipped).local shouldBe
            mapOf("Ch1.cbz" to LocalChoice.KEEP_LOCAL, "Ch4.cbz" to LocalChoice.KEEP_BOTH)
    }

    @Test
    fun `a section's All sets every row in it`() {
        val review = review(
            listOf(chapter(1, 1.0, "Alpha"), chapter(2, 2.0, "Alpha")),
            listOf(chapter(11, 1.0, "Beta"), chapter(12, 2.0, "Beta")),
        )
        val moved = review.start().setSection(review, ReviewSection.OTHER_GROUP, moving = true)
        moved.rows.map { it.onto } shouldBe listOf(true, true)
        moved.setSection(review, ReviewSection.OTHER_GROUP, moving = false).ontoCount shouldBe 0
    }

    @Test
    fun `moving onto a taken target sends the other row to not moved`() {
        val old = listOf(chapter(1, 1.0, "Alpha"), chapter(2, 1.0, "Alpha", name = "Ch. 1 again"))
        val targets = listOf(chapter(11, 1.0, "Alpha"), chapter(12, 2.0, "Alpha"))
        val review = review(old, targets)
        val state = review.start().pick(review, 2L, targets[0])
        state.rows.map { it.onto } shouldBe listOf(false, true)
        state.rows[1].target?.id shouldBe 11
    }

    @Test
    fun `picking keeps the row in its section and moves it`() {
        val old = listOf(chapter(1, 1.0, "Alpha"))
        val targets = listOf(chapter(11, 1.0, "Beta"), chapter(12, 1.0, "Gamma"))
        val review = review(old, targets)
        val picked = review.start().pick(review, 1L, targets[1])
        picked.rows.single().target?.id shouldBe 12
        picked.rows.single().onto shouldBe true
        picked.rows.single().section shouldBe ReviewSection.OTHER_GROUP

        // A downloaded pick means replacing it
        val downloaded = review(old, targets, downloaded = setOf(12))
        val replacing = downloaded.start().pick(downloaded, 1L, targets[1]).rows.single()
        replacing.replaces shouldBe true

        // Skip in the picker
        picked.pick(review, 1L, null).rows.single().onto shouldBe false
    }

    @Test
    fun `replanning keeps a manual pick while its target is free`() {
        val old = listOf(chapter(1, 1.0, "Alpha"), chapter(2, 2.0, "Alpha"))
        val targets = listOf(chapter(11, 1.0, "Beta"), chapter(12, 2.0, "Beta"), chapter(13, 3.0, "Beta"))
        val review = review(old, targets)
        val picked = review.start().pick(review, 1L, targets[2])
        val replanned = picked.replan(review, MatchOptions(allowAnyGroup = true))
        replanned.rows.map { it.target?.id } shouldBe listOf(13L, 12L)
        replanned.rows.map { it.onto } shouldBe listOf(true, true)
        replanned.rows.map { it.section } shouldBe listOf(ReviewSection.OTHER_GROUP, ReviewSection.FINE)
        replanned.picks shouldBe mapOf(1L to 13L)
    }

    @Test
    fun `picking a target another row picked takes it from that row for good`() {
        val old = listOf(chapter(1, 1.0, "Alpha"), chapter(2, 2.0, "Alpha"))
        val targets = listOf(chapter(11, 1.0, "Beta"), chapter(12, 2.0, "Beta"), chapter(13, 3.0, "Beta"))
        val review = review(old, targets)
        val state = review.start()
            .pick(review, 1L, targets[2])
            .pick(review, 2L, targets[2])
        state.picks shouldBe mapOf(2L to 13L)
        state.rows.map { it.onto } shouldBe listOf(false, true)
        val replanned = state.replan(review, MatchOptions(allowAnyGroup = true))
        replanned.rows.map { it.target?.id } shouldBe listOf(11L, 13L)
    }

    @Test
    fun `nothing not moved never deletes, whatever the remembered choice`() {
        val review = review(
            listOf(chapter(1, 1.0, "Alpha")),
            listOf(chapter(11, 1.0, "Alpha")),
            notMoved = NotMovedAction.DELETE,
        )
        val decisions = review.decide()
        decisions.notMovedCount shouldBe 0
        decisions.notMoved shouldBe NotMovedAction.KEEP
        chaptersToDelete(decisions, shared = false) shouldBe emptyList()
    }

    @Test
    fun `skip all keeps when the not-moved choice wasn't shown`() {
        // Everything moves, so the screen hides the choice; the run carried Delete
        val review = review(
            listOf(chapter(1, 1.0, "Alpha"), chapter(2, 2.0, "Alpha", name = "Part B")),
            listOf(chapter(11, 1.0, "Alpha"), chapter(12, 2.0, "Alpha", name = "2a"), chapter(13, 2.0, "Alpha")),
            notMoved = NotMovedAction.DELETE,
        )
        val start = review.start()
        start.notMovedCount shouldBe 0
        val skipped = start.skipAll(review)
        skipped.notMoved shouldBe NotMovedAction.KEEP
        val decisions = review.decide(skipped)
        decisions.notMovedCount shouldBe 2
        decisions.notMoved shouldBe NotMovedAction.KEEP
        chaptersToDelete(decisions, shared = false) shouldBe emptyList()

        // Shown (something wasn't moving): Skip all still keeps
        mixed(notMoved = NotMovedAction.DELETE).start().skipAll(review).notMoved shouldBe NotMovedAction.KEEP
    }

    @Test
    fun `a review never starts at Delete unless this run chose it`() {
        startingNotMoved(null, NotMovedAction.DELETE) shouldBe NotMovedAction.KEEP
        startingNotMoved(null, NotMovedAction.TO_LOCAL) shouldBe NotMovedAction.TO_LOCAL
        startingNotMoved(NotMovedAction.DELETE, NotMovedAction.KEEP) shouldBe NotMovedAction.DELETE
    }

    @Test
    fun `delete takes only the listed downloads that don't move`() {
        val review = mixed(notMoved = NotMovedAction.DELETE)
        val decisions = review.decide()
        // 1 and 3 move; 5's copy on the new entry is kept, so its old file is not moved
        chaptersToDelete(decisions, shared = false).map { it.id } shouldBe listOf(2L, 4L, 5L)
        // A shared folder: the new entry's files can carry the same names
        chaptersToDelete(decisions, shared = true) shouldBe emptyList()
        // Keep and To Local delete nothing
        chaptersToDelete(review.decide(review.start().withNotMoved(NotMovedAction.KEEP)), false) shouldBe emptyList()
        chaptersToDelete(review.decide(review.start().withNotMoved(NotMovedAction.TO_LOCAL)), false) shouldBe
            emptyList()
        // A chosen move is never deleted, also when it fails later: Mihon's whole-folder delete never runs
        val reviewed = ReviewedDownloads(
            current = null,
            target = null,
            currentSource = null,
            moves = null,
            notMoved = NotMovedAction.DELETE,
            toDelete = chaptersToDelete(decisions, shared = false),
            toLocal = chaptersToLocal(decisions),
            local = emptyMap(),
        )
        reviewed.counts.failed = 2
        reviewed.deleteOld shouldBe false
        reviewed.toLocal shouldBe emptyList()
        reviewed.toDelete.map { it.id }.none { id -> decisions.moves.any { it.old.id == id } } shouldBe true
    }

    @Test
    fun `replanning keeps the moves and skips set by hand`() {
        val old = listOf(chapter(1, 1.0, "Alpha"), chapter(2, 2.0, "Alpha"), chapter(3, 3.0, "Alpha"))
        val targets = listOf(chapter(11, 1.0, "Alpha"), chapter(12, 2.0, "Beta"), chapter(13, 3.0, "Beta"))
        val review = review(old, targets)
        val set = review.start()
            .setMoving(review, setOf(1L), false)
            .setSection(review, ReviewSection.OTHER_GROUP, moving = false)
        set.rows.map { it.onto } shouldBe listOf(false, false, false)
        val replanned = set.replan(review, MatchOptions(allowAnyGroup = true))
        replanned.rows.map { it.section } shouldBe listOf(ReviewSection.FINE, ReviewSection.FINE, ReviewSection.FINE)
        // Set by hand: stays skipped; 3 was never touched, so any group moves it
        replanned.rows.map { it.onto } shouldBe listOf(false, false, false)
        val untouched = review.start()
            .setMoving(review, setOf(1L), false)
            .replan(review, MatchOptions(allowAnyGroup = true))
        untouched.rows.map { it.onto } shouldBe listOf(false, true, true)

        // A row moved by hand holds its target, also when the plan would now give it another
        val withGamma = review(old, targets + chapter(16, 2.0, "Gamma"))
        val moved = withGamma.start().setMoving(withGamma, setOf(2L), true)
        moved.rows[1].target?.id shouldBe 12
        val mapping = MatchOptions(groupMapping = mapOf("alpha" to "gamma"))
        val mapped = moved.replan(withGamma, mapping)
        mapped.rows[1].target?.id shouldBe 12
        mapped.rows[1].onto shouldBe true
        mapped.chosen shouldBe mapOf(2L to true)
        // 1 matched by group alone, so the mapping takes its move: named, 2 isn't
        moved.displaced(mapped, emptySet()).map { it.old.id to it.onto } shouldBe listOf(1L to false)
        // Not moved by hand: the plan's new target, and the change is named
        val untouchedMapped = withGamma.start().replan(withGamma, mapping)
        untouchedMapped.rows[1].target?.id shouldBe 16
        val named = withGamma.start().displaced(untouchedMapped, emptySet())
        named.map { it.old.id to it.onto } shouldBe listOf(1L to false, 2L to true)
    }

    @Test
    fun `an unsure match whose target is downloaded isn't moved by default`() {
        val old = listOf(chapter(3, 3.0, "Alpha", name = "Part A"))
        val targets = listOf(chapter(13, 3.0, "Alpha", name = "3a"), chapter(14, 3.0, "Alpha", name = "3b"))
        val review = review(old, targets, downloaded = setOf(13, 14))
        val row = review.start().rows.single()
        row.move.ambiguous shouldBe true
        row.onto shouldBe false
        ReviewRow.of(row.move.copy(targetDownloaded = true, sameGroup = true), MatchOptions()).onto shouldBe false
    }

    @Test
    fun `no two moving rows ever share a target`() {
        val old = listOf(
            chapter(1, 1.0, "Alpha"),
            chapter(2, 1.0, "Alpha", name = "Ch. 1 again"),
            chapter(3, 2.0, "Alpha"),
            chapter(4, 3.0, "Alpha", name = "Part A"),
            chapter(5, 4.0, "Alpha"),
        )
        val targets = listOf(
            chapter(11, 1.0, "Alpha"),
            chapter(12, 2.0, "Beta"),
            chapter(13, 3.0, "Alpha", name = "3a"),
            chapter(14, 3.0, "Alpha", name = "3b"),
            chapter(15, 4.0, "Gamma"),
            chapter(16, 2.0, "Gamma"),
        )
        val review = review(old, targets, downloaded = setOf(14))
        fun ReviewState.check(): ReviewState = also { state ->
            val taken = state.rows.filter { it.onto }.map { it.target?.id }
            taken shouldBe taken.distinct()
        }
        review.start().check()
            .setSection(review, ReviewSection.OTHER_GROUP, moving = true).check()
            .pick(review, 2L, targets[0]).check()
            .setRows(review, old.mapTo(HashSet()) { it.id }, moving = true).check()
            .replan(review, MatchOptions(allowAnyGroup = true)).check()
            .pick(review, 5L, targets[5]).check()
            .setSection(review, ReviewSection.UNSURE, moving = true).check()
            .pick(review, 1L, targets[3]).check()
            .replan(review, MatchOptions(groupMapping = mapOf("alpha" to "beta"))).check()
            .setMoving(review, old.mapTo(HashSet()) { it.id }, true).check()
            .replan(review, MatchOptions()).check()
    }

    @Test
    fun `to local takes only the listed downloads that don't move`() {
        val review = mixed()
        chaptersToLocal(review.decide()) shouldBe emptyList()
        chaptersToLocal(review.decide(review.start().withNotMoved(NotMovedAction.TO_LOCAL))).map { it.id } shouldBe
            listOf(2L, 4L, 5L)
    }

    @Test
    fun `a file a planned move names is never deleted or moved with another download`() {
        // 1 moves; 2 is a duplicate upload whose legacy name is 1's; 3 has its own file
        val one = chapter(1, 1.0, "Alpha")
        val two = chapter(2, 1.0, "Alpha", name = "Ch. 1 again")
        val three = chapter(3, 3.0, "Alpha")
        val names = mapOf(1L to listOf("Alpha_Ch. 1"), 2L to listOf("Alpha_Ch. 1"), 3L to listOf("Alpha_Ch. 3"))
        val files = notMovedFiles(listOf(two, three), listOf(one), { names.getValue(it.id) }, { it })
        files.map { (chapter, found) -> chapter.id to found } shouldBe
            listOf(2L to emptyList(), 3L to listOf("Alpha_Ch. 3"))

        // Two not-moved downloads sharing a file: it goes once, with the first
        val shared = notMovedFiles(listOf(one, two), emptyList(), { names.getValue(it.id) }, { it })
        shared.map { it.files } shouldBe listOf(listOf("Alpha_Ch. 1"), emptyList())
    }

    @Test
    fun `a row a pick takes the target from is named and gets its match back when the pick moves away`() {
        val picked = chapter(1, 150.0, "Beta", name = "Ch. 150")
        val conflict = chapter(2, 147.0, "Alpha", name = "Ch. 147")
        val targets = listOf(chapter(11, 147.0, "Alpha", name = "Ch. 147"), chapter(12, 149.0, "Alpha"))
        val review = review(listOf(picked, conflict), targets, downloaded = setOf(11))
        val start = review.start()
        start.rows.map { it.section } shouldBe listOf(ReviewSection.NO_MATCH, ReviewSection.DOWNLOADED)

        val taken = start.pick(review, 1L, targets[0])
        taken.rows.map { it.target?.id } shouldBe listOf(11L, null)
        taken.rows[0].replaces shouldBe true
        // 2 wasn't moving, so nothing it would do changed: not named
        start.displaced(taken, setOf(1L)) shouldBe emptyList()

        // Any group keeps the pick and the row without a target
        val anyGroup = taken.replan(review, MatchOptions(allowAnyGroup = true))
        anyGroup.rows.map { it.target?.id } shouldBe listOf(11L, null)

        // The pick moves on: the row has its match again, in its section, not moved
        val elsewhere = anyGroup.pick(review, 1L, targets[1])
        elsewhere.rows.map { it.target?.id } shouldBe listOf(12L, 11L)
        elsewhere.rows[1].section shouldBe ReviewSection.DOWNLOADED
        elsewhere.rows[1].onto shouldBe false
        anyGroup.displaced(elsewhere, setOf(1L)) shouldBe emptyList()

        // Skip in the picker lets the target go too
        val skipped = taken.pick(review, 1L, null)
        skipped.rows.map { it.target?.id } shouldBe listOf(null, 11L)
        skipped.picks shouldBe emptyMap()
    }

    @Test
    fun `replanning names the rows whose move it changes`() {
        val review = mixed()
        val start = review.start()
        val anyGroup = start.replan(review, MatchOptions(allowAnyGroup = true))
        // The other group's upload starts moving
        start.displaced(anyGroup, emptySet()).map { it.old.id to it.target?.id } shouldBe listOf(2L to 12L)
        // Any group off again: the other group's upload no longer moves
        val named = anyGroup.displaced(anyGroup.replan(review, MatchOptions()), emptySet())
        named.map { it.old.id to it.onto } shouldBe listOf(2L to false)
    }

    @Test
    fun `a run's summary adds up every migration`() {
        val summary = DownloadsAnnouncer.Summary()
        val first = ReviewedDownloads(null, null, null, null, NotMovedAction.KEEP, emptyList(), emptyList(), emptyMap())
        val second =
            ReviewedDownloads(null, null, null, null, NotMovedAction.KEEP, emptyList(), emptyList(), emptyMap())
        first.counts.placed = 3
        first.counts.failed = 1
        second.counts.placed = 2
        second.counts.deleted = 4
        summary.add(first) shouldBe true
        summary.add(second) shouldBe false
        val total = summary.total()
        total.placed shouldBe 5
        total.failed shouldBe 1
        total.deleted shouldBe 4
    }

    @Test
    fun `a pick never shifts a row moved by hand, and names every row it does shift`() {
        // Two parts of chapter 3 drawing from two uploads: an unsure match each
        val old = listOf(chapter(1, 3.0, "Alpha", name = "Part A"), chapter(2, 3.0, "Alpha", name = "Part B"))
        val targets = listOf(
            chapter(13, 3.0, "Alpha", name = "3a"),
            chapter(14, 3.0, "Alpha", name = "3b"),
            chapter(15, 4.0, "Alpha", name = "4"),
        )
        val review = review(old, targets)
        val start = review.start()
        start.rows.map { it.target?.id } shouldBe listOf(13L, 14L)

        // Not set by hand: 1 picking elsewhere lets the plan move 2 onto 13, and that is named with where it goes
        val shifted = start.pick(review, 1L, targets[2])
        start.displaced(shifted, setOf(1L)).map { Triple(it.old.id, it.target?.id, it.onto) } shouldBe
            listOf(Triple(2L, 13L, true))

        // Moved by hand: 2 holds 14
        val set = start.setMoving(review, setOf(2L), true)
        val elsewhere = set.pick(review, 1L, targets[2])
        elsewhere.rows.map { it.target?.id to it.onto } shouldBe listOf(15L to true, 14L to true)
        set.displaced(elsewhere, setOf(1L)) shouldBe emptyList()

        // A pick of its very target takes it, and says where 2 ends up
        val taken = elsewhere.pick(review, 1L, targets[1])
        elsewhere.displaced(taken, setOf(1L)).map { Triple(it.old.id, it.target?.id, it.onto) } shouldBe
            listOf(Triple(2L, 13L, true))
        taken.chosen shouldBe mapOf(1L to true)
    }

    @Test
    fun `a row moved by hand keeps its move through a replan`() {
        // 1's match 11 is downloaded, so it isn't moved by default; Replace by hand, by pick or on the row
        val old = listOf(chapter(1, 1.0, "Alpha"))
        val targets = listOf(chapter(11, 1.0, "Alpha"), chapter(12, 1.0, "Beta"))
        val review = review(old, targets, downloaded = setOf(11))
        val replace = review.start().pick(review, 1L, targets[0])
        replace.rows.single().replaces shouldBe true
        val replanned = replace.replan(review, MatchOptions(allowAnyGroup = true))
        replanned.rows.single().replaces shouldBe true
        replace.displaced(replanned, emptySet()) shouldBe emptyList()

        // On the row itself: a group mapping would now match it to 12, it stays on 11
        val start = review.start()
        val row = start.rows.single()
        val set = start.setMoving(review, setOf(1L), true)
        set.rows.single().target?.id shouldBe row.target?.id
        set.rows.single().onto shouldBe true
        set.replan(review, MatchOptions(groupMapping = mapOf("alpha" to "beta"))).rows.single().let {
            it.target?.id shouldBe row.target?.id
            it.onto shouldBe true
        }
    }

    @Test
    fun `skip in the picker stays a skip when the row gets its match back`() {
        val old = listOf(chapter(1, 1.0, "Alpha"))
        val targets = listOf(chapter(11, 1.0, "Alpha"), chapter(12, 1.0, "Beta"))
        val review = review(old, targets)
        review.start().rows.single().onto shouldBe true
        val picked = review.start().pick(review, 1L, targets[1])
        val skipped = picked.pick(review, 1L, null)
        // The plan gives it 11 again, its natural match, but it was skipped by hand
        skipped.rows.single().target?.id shouldBe 11
        skipped.rows.single().onto shouldBe false
        skipped.chosen shouldBe mapOf(1L to false)
        skipped.replan(review, MatchOptions(allowAnyGroup = true)).rows.single().onto shouldBe false
    }

    @Test
    fun `a picked row that stops moving lets its target go`() {
        val picked = chapter(1, 150.0, "Beta", name = "Ch. 150")
        val native = chapter(2, 147.0, "Alpha", name = "Ch. 147")
        val targets = listOf(chapter(11, 147.0, "Alpha", name = "Ch. 147"), chapter(12, 149.0, "Alpha"))
        val review = review(listOf(picked, native), targets, downloaded = setOf(11))
        val taken = review.start().pick(review, 1L, targets[0])
        taken.rows.map { it.target?.id } shouldBe listOf(11L, null)

        // Keep on the picked row: the pick goes, the native row has its match again
        val kept = taken.setMoving(review, setOf(1L), false)
        kept.picks shouldBe emptyMap()
        kept.rows.map { it.target?.id } shouldBe listOf(null, 11L)
        kept.rows.map { it.onto } shouldBe listOf(false, false)
        kept.rows[1].section shouldBe ReviewSection.DOWNLOADED

        // The same through the section's All Skip and through Skip all
        val section = taken.rows[0].section
        taken.setSection(review, section, moving = false).rows.map { it.target?.id } shouldBe listOf(null, 11L)
        taken.setRows(review, setOf(1L), moving = false).picks shouldBe emptyMap()
        taken.skipAll(review).let { all ->
            all.picks shouldBe emptyMap()
            all.ontoCount shouldBe 0
        }

        // Picked rows always move, so a picked target is only ever held by a moving row
        listOf(taken, kept).forEach { state ->
            state.picks.keys.all { id -> state.rows.single { it.old.id == id }.onto } shouldBe true
        }
    }

    @Test
    fun `local clashes with identical copies start at keep local, only rows shown in the clash state`() {
        val review = mixed(
            notMoved = NotMovedAction.TO_LOCAL,
            localClashes = mapOf(1L to "Ch1.cbz", 2L to "Ch2.cbz", 4L to "Ch4.cbz"),
        )
        // 1 is moving: never shown under Already in Local, so it never gets the default
        val state = review.start().withLocalDefaults(review, setOf(1L, 4L))
        state.localChoice(4L) shouldBe LocalChoice.KEEP_LOCAL
        state.localChoice(2L) shouldBe LocalChoice.KEEP_BOTH
        state.localChoice(1L) shouldBe LocalChoice.KEEP_BOTH
        review.decide(state).local shouldBe
            mapOf("Ch2.cbz" to LocalChoice.KEEP_BOTH, "Ch4.cbz" to LocalChoice.KEEP_LOCAL)
        // Only the default is checked again when the files move
        review.decide(state).localVerify shouldBe setOf("Ch4.cbz")
        // Skip all: nothing goes to Local
        review.decide(state.skipAll(review)).let {
            it.notMoved shouldBe NotMovedAction.KEEP
            it.local shouldBe emptyMap()
        }

        // Still the user's to change; set by hand it is no longer checked again
        val byHand = state.setLocal(listOf(4L), LocalChoice.KEEP_LOCAL).setLocal(listOf(2L), LocalChoice.KEEP_LOCAL)
        review.decide(byHand).localVerify shouldBe emptySet()
        state.setLocal(listOf(4L), LocalChoice.KEEP_BOTH).localChoice(4L) shouldBe LocalChoice.KEEP_BOTH
        // A row set by hand earlier keeps its choice when the identical copies are found
        review.start().setLocal(listOf(4L), LocalChoice.KEEP_BOTH).withLocalDefaults(review, setOf(4L))
            .localChoice(4L) shouldBe LocalChoice.KEEP_BOTH
    }

    @Test
    fun `a row that moves loses the identical default for good`() {
        val review = mixed(notMoved = NotMovedAction.TO_LOCAL, localClashes = mapOf(2L to "Ch2.cbz"))
        val state = review.start().withLocalDefaults(review, setOf(2L))
        state.localChoice(2L) shouldBe LocalChoice.KEEP_LOCAL
        val back = state.setMoving(review, setOf(2L), true).setMoving(review, setOf(2L), false)
        back.localChoice(2L) shouldBe LocalChoice.KEEP_BOTH
        state.setMoving(review, setOf(2L), true).skipAll(review).localChoice(2L) shouldBe LocalChoice.KEEP_BOTH
        // Through a replan too (any group moves the other group's upload)
        state.replan(review, MatchOptions(allowAnyGroup = true)).localDefault shouldBe emptySet()
    }

    @Test
    fun `identical copies are only read for same-sized files, up to a total`() {
        val names = mapOf(1L to "A.cbz", 2L to "B.cbz", 3L to "C.cbz", 4L to "D.cbz", 5L to "E.cbz")
        val old = mapOf("A.cbz" to 10L, "B.cbz" to 20L, "C.cbz" to 30L, "D.cbz" to 0L, "E.cbz" to 5L)
        val local = mapOf("a.cbz" to 10L, "b.cbz" to 21L, "c.cbz" to 30L, "d.cbz" to 0L, "e.cbz" to 5L)
        identicalCandidates(names, old, local, limit = 100) shouldBe listOf(1L, 3L, 5L)
        // C doesn't fit after A; E still does
        identicalCandidates(names, old, local, limit = 20) shouldBe listOf(1L, 5L)
        identicalCandidates(names, old, emptyMap(), limit = 100) shouldBe emptyList()
    }

    @Test
    fun `a download whose files another one takes goes with it, one a move holds is kept`() {
        val one = chapter(1, 1.0, "Alpha")
        val two = chapter(2, 1.0, "Alpha", name = "Ch. 1 again")
        val three = chapter(3, 3.0, "Alpha")
        val four = chapter(4, 3.0, "Alpha", name = "Ch. 3 again")
        val names = mapOf(
            1L to listOf("Alpha_Ch. 1"),
            2L to listOf("Alpha_Ch. 1"),
            3L to listOf("Alpha_Ch. 3"),
            4L to listOf("Alpha_Ch. 3"),
        )
        // 1 moves; 2 shares its file (held); 4 shares 3's file (goes with 3)
        val files = notMovedFiles(listOf(two, three, four), listOf(one), { names.getValue(it.id) }, { it })
        files.map { Triple(it.chapter.id, it.with?.id, it.held) } shouldBe
            listOf(Triple(2L, null, true), Triple(3L, null, false), Triple(4L, 3L, false))
        // No files at all: neither
        notMovedFiles(listOf(chapter(5, 5.0)), emptyList(), { emptyList<String>() }, { it }).single().let {
            it.held shouldBe false
            it.with shouldBe null
        }
    }

    @Test
    fun `to local that never ran counts as failed`() {
        val chapters = listOf(chapter(1, 1.0), chapter(2, 2.0))
        val reviewed = ReviewedDownloads(
            null, null, null, null, NotMovedAction.TO_LOCAL, emptyList(), chapters, emptyMap(), replace = true,
        )
        val summary = DownloadsAnnouncer.Summary()
        summary.add(reviewed)
        summary.total().failed shouldBe 2
        reviewed.localRan = true
        reviewed.counts.toLocal = 2
        summary.total().failed shouldBe 0
        summary.total().toLocal shouldBe 2
    }

    @Test
    fun `a duplicate upload whose file a move takes goes with it, on screen and in the decisions`() {
        // 1 and 2 are two uploads of one chapter downloaded under one file name; 1 moves, 2 has no match
        val old = listOf(
            chapter(1, 1.0, "Alpha"),
            chapter(2, 1.0, "Beta", name = "Ch. 1 Beta"),
            chapter(3, 3.0, "Gamma"),
        )
        val targets = listOf(chapter(11, 1.0, "Alpha"))
        val names = mapOf(1L to listOf("Ch1.cbz"), 2L to listOf("Ch1.cbz"), 3L to listOf("Ch3.cbz"))
        val review = review(
            old,
            targets,
            notMoved = NotMovedAction.DELETE,
            localClashes = mapOf(2L to "Ch1.cbz"),
            fileNames = names,
        )
        val state = review.start()
        state.rows.map { it.onto } shouldBe listOf(true, false, false)
        state.held(review) shouldBe setOf(2L)
        val decisions = review.decide(state)
        decisions.notMovedChapters.map { it.id } shouldBe listOf(3L)
        chaptersToDelete(decisions, shared = false).map { it.id } shouldBe listOf(3L)
        // To Local: never asked about Local for a download that stays
        val toLocal = state.withNotMoved(NotMovedAction.TO_LOCAL)
        toLocal.localRows(review) shouldBe emptyList()
        chaptersToLocal(review.decide(toLocal)).map { it.id } shouldBe listOf(3L)
        // Once 1 doesn't move either, 2 is deleted like any other
        val skipped = state.setMoving(review, setOf(1L), false)
        skipped.held(review) shouldBe emptySet()
        chaptersToDelete(review.decide(skipped), shared = false).map { it.id } shouldBe listOf(1L, 2L, 3L)
    }

    @Test
    fun `a duplicate a move takes along goes with that move, not to the not-moved choice`() {
        val old = listOf(chapter(1, 1.0, "Alpha"), chapter(2, 1.0, "Beta", name = "Ch. 1 Beta"))
        val targets = listOf(chapter(11, 1.0, "Alpha"))
        val names = mapOf(1L to listOf("Ch1.cbz"), 2L to listOf("Ch1.cbz"))
        val review = review(old, targets, notMoved = NotMovedAction.DELETE, fileNames = names)
        val state = review.start()
        state.fileShares(review).heldBy.mapValues { it.value.old.id } shouldBe mapOf(2L to 1L)
        // Nothing else is not moved: the choice isn't shown, so nothing is deleted and Skip all keeps
        state.notMovedShown(review) shouldBe 0
        review.decide(state).notMoved shouldBe NotMovedAction.KEEP
        state.skipAll(review).notMoved shouldBe NotMovedAction.KEEP
        // Never counted as kept in the closing message: it has no work of its own
        val nothing =
            ReviewedDownloads(null, null, null, null, NotMovedAction.DELETE, emptyList(), emptyList(), emptyMap())
        nothing.hasWork shouldBe false
    }

    @Test
    fun `a clash row that becomes held drops its default and skip all keeps both`() {
        // 1 and 2 are uploads of one file; 2 matches, 1 doesn't; 3 has no match (the not-moved choice stays shown)
        val old = listOf(
            chapter(1, 1.0, "Beta", name = "Ch. 1 Beta"),
            chapter(2, 1.0, "Alpha"),
            chapter(3, 3.0, "Gamma"),
        )
        val targets = listOf(chapter(11, 1.0, "Alpha"))
        val names = mapOf(1L to listOf("Ch1.cbz"), 2L to listOf("Ch1.cbz"), 3L to listOf("Ch3.cbz"))
        val review = review(
            old,
            targets,
            notMoved = NotMovedAction.TO_LOCAL,
            localClashes = mapOf(1L to "Ch1.cbz", 2L to "Ch1.cbz"),
            fileNames = names,
        )
        review.start().held(review) shouldBe setOf(1L)
        // 2 skipped: 1 takes the file first, so only 1 is in the clash state, 2 goes as 1 does
        val skipped = review.start().setMoving(review, setOf(2L), false)
        skipped.localRows(review).map { it.old.id } shouldBe listOf(1L)
        skipped.fileShares(review).with shouldBe mapOf(2L to 1L)
        val identical = skipped.withLocalDefaults(review, setOf(1L, 2L))
        identical.localDefault shouldBe setOf(1L)
        // 2 moves again: 1 goes along with it and loses the default for good
        val moved = identical.setMoving(review, setOf(2L), true)
        moved.held(review) shouldBe setOf(1L)
        moved.localDefault shouldBe emptySet()
        // Skip all: nothing goes to Local either way
        review.decide(moved.skipAll(review)).local shouldBe emptyMap()
        review.decide(identical.skipAll(review)).local shouldBe emptyMap()
    }

    @Test
    fun `duplicates sharing a file are asked about Local once, by the row that takes the file`() {
        val old = listOf(chapter(1, 1.0, "Alpha"), chapter(2, 1.0, "Beta", name = "Ch. 1 Beta"))
        val review = review(
            old,
            emptyList(),
            notMoved = NotMovedAction.TO_LOCAL,
            localClashes = mapOf(1L to "Ch1.cbz", 2L to "Ch1.cbz"),
            fileNames = mapOf(1L to listOf("Ch1.cbz"), 2L to listOf("Ch1.cbz")),
        )
        val state = review.start().setLocal(listOf(1L), LocalChoice.KEEP_LOCAL)
        state.localRows(review).map { it.old.id } shouldBe listOf(1L)
        // A choice left on the other row never overrides the owner's
        review.decide(state.setLocal(listOf(2L), LocalChoice.KEEP_NEW)).local shouldBe
            mapOf("Ch1.cbz" to LocalChoice.KEEP_LOCAL)
        chaptersToLocal(review.decide(state)).map { it.id } shouldBe listOf(1L, 2L)
    }

    @Test
    fun `a folder shared with the new entry never deletes`() {
        val review = review(
            listOf(chapter(1, 1.0, "Alpha"), chapter(2, 2.0, "Alpha")),
            listOf(chapter(11, 1.0, "Alpha")),
            notMoved = NotMovedAction.DELETE,
            shared = true,
        )
        review.start().notMoved shouldBe NotMovedAction.KEEP
        review.decide(review.start().withNotMoved(NotMovedAction.DELETE)).notMoved shouldBe NotMovedAction.KEEP
        review.decide(review.start().withNotMoved(NotMovedAction.TO_LOCAL)).notMoved shouldBe NotMovedAction.TO_LOCAL
    }

    @Test
    fun `identical copies found after a change report it, so its undo can be withdrawn`() = runBlocking<Unit> {
        val review = review(
            listOf(chapter(1, 1.0, "Alpha")),
            emptyList(),
            notMoved = NotMovedAction.TO_LOCAL,
            localClashes = mapOf(1L to "Ch1.cbz"),
        ).let {
            DownloadReview(
                it.title, it.oldSourceName, it.targetSourceName, it.oldChapters, it.targets, it.targetDownloaded,
                it.options, it.plan, it.notMoved, it.copy, it.position, it.localClashes,
                localIdentical = { setOf(1L) },
            )
        }
        val pending = DownloadReviewRequests.Pending(review, CompletableDeferred())
        pending.applyLocalIdentical() shouldBe true
        pending.state.value.localChoice(1L) shouldBe LocalChoice.KEEP_LOCAL
        // Once per review
        pending.applyLocalIdentical() shouldBe false
    }

    @Test
    fun `identical copies apply only while To Local is the choice`() = runBlocking<Unit> {
        val review = review(
            listOf(chapter(1, 1.0, "Alpha")),
            emptyList(),
            notMoved = NotMovedAction.TO_LOCAL,
            localClashes = mapOf(1L to "Ch1.cbz"),
        ).let {
            DownloadReview(
                it.title, it.oldSourceName, it.targetSourceName, it.oldChapters, it.targets, it.targetDownloaded,
                it.options, it.plan, it.notMoved, it.copy, it.position, it.localClashes,
                localIdentical = { setOf(1L) },
            )
        }
        val pending = DownloadReviewRequests.Pending(review, CompletableDeferred())
        // Switched away while the files were read: left for the next time To Local shows
        pending.update { it.withNotMoved(NotMovedAction.KEEP) }
        pending.applyLocalIdentical() shouldBe false
        pending.update { it.withNotMoved(NotMovedAction.TO_LOCAL) }
        pending.applyLocalIdentical() shouldBe true
        pending.state.value.localChoice(1L) shouldBe LocalChoice.KEEP_LOCAL
    }

    @Test
    fun `skip all keeps whether or not the not-moved choice was shown`() {
        val old = listOf(chapter(1, 1.0, "Alpha"), chapter(2, 2.0, "Alpha"))
        val targets = listOf(chapter(11, 1.0, "Alpha"), chapter(12, 2.0, "Alpha"))
        val review = review(old, targets, notMoved = NotMovedAction.TO_LOCAL)
        val state = review.start()
        // Everything moves: the choice isn't on screen
        state.choiceShown(review) shouldBe false
        val skipped = state.skipAll(review)
        skipped.notMoved shouldBe NotMovedAction.KEEP
        // After the skip the choice would show: whether it carries on is decided before it
        skipped.choiceShown(review) shouldBe true
        // Shown: Skip all still keeps
        val partly = state.setMoving(review, setOf(2L), false)
        partly.choiceShown(review) shouldBe true
        partly.skipAll(review).notMoved shouldBe NotMovedAction.KEEP
    }

    @Test
    fun `a row named only by a move's other files stays with the old entry`() {
        // 1 moves its first file "Ch1" only; 2 is named by its second ("Ch1.cbz"), 3 by its first
        val old = listOf(
            chapter(1, 1.0, "Alpha"),
            chapter(2, 1.0, "Beta", name = "Ch. 1 Beta"),
            chapter(3, 1.0, "Gamma", name = "Ch. 1 Gamma"),
        )
        val targets = listOf(chapter(11, 1.0, "Alpha"))
        val names = mapOf(1L to listOf("Ch1", "Ch1.cbz"), 2L to listOf("Ch1.cbz"), 3L to listOf("Ch1"))
        val review = review(
            old,
            targets,
            notMoved = NotMovedAction.TO_LOCAL,
            localClashes = mapOf(2L to "Ch1.cbz"),
            fileNames = names,
        )
        val state = review.start()
        val shares = state.fileShares(review)
        shares.heldBy.mapValues { it.value.old.id } shouldBe mapOf(3L to 1L)
        shares.kept shouldBe setOf(2L)
        // Neither is the not-moved choice's: it isn't shown, nothing asks about Local
        state.notMovedShown(review) shouldBe 0
        state.choiceShown(review) shouldBe false
        state.localRows(review) shouldBe emptyList()
        // 2 stays listed, so the file work counts it kept; the choice falls back to Keep
        val decisions = review.decide(state)
        decisions.notMovedChapters.map { it.id } shouldBe listOf(2L)
        decisions.notMoved shouldBe NotMovedAction.KEEP
    }

    @Test
    fun `a row skipped by hand never takes a match from a row that may move`() {
        // 1 is skipped by hand; its natural match 11 is the only one 2 has too
        val old = listOf(chapter(1, 1.0, "Alpha"), chapter(2, 1.0, "Alpha", name = "Ch. 1 again"))
        val targets = listOf(chapter(11, 1.0, "Alpha"))
        val review = review(old, targets)
        val start = review.start()
        start.rows.map { it.target?.id to it.onto } shouldBe listOf(11L to true, null to false)
        val skipped = start.setMoving(review, setOf(1L), false)
        val replanned = skipped.replan(review, MatchOptions(allowAnyGroup = true))
        replanned.rows.map { it.target?.id to it.onto } shouldBe listOf(null to false, 11L to true)
        replanned.chosen shouldBe mapOf(1L to false)
        // Named: 2 starts moving onto 11
        skipped.displaced(replanned, emptySet()).map { it.old.id to it.target?.id } shouldBe listOf(2L to 11L)
    }

    @Test
    fun `a row that gets its match back and moves again is named`() {
        val old = listOf(chapter(1, 1.0, "Alpha"), chapter(2, 2.0, "Alpha"))
        val targets = listOf(chapter(11, 1.0, "Alpha"), chapter(12, 2.0, "Alpha"))
        val review = review(old, targets)
        val taken = review.start().pick(review, 2L, targets[0])
        review.start().displaced(taken, setOf(2L)).map { it.old.id to it.onto } shouldBe listOf(1L to false)
        // The pick moves away: 1 moves onto 11 again, from no target at all
        taken.rows[0].target shouldBe null
        val back = taken.pick(review, 2L, targets[1])
        taken.displaced(back, setOf(2L)).map { it.old.id to it.target?.id } shouldBe listOf(1L to 11L)
    }

    @Test
    fun `a row a move takes along never moves on its own, by row, section or selection`() {
        // 1 and 2 are uploads of one file; 1 moves onto 11, 2 has another group's chapter 12
        val old = listOf(chapter(1, 1.0, "Alpha"), chapter(2, 1.0, "Beta", name = "Ch. 1 Beta"))
        val targets = listOf(chapter(11, 1.0, "Alpha"), chapter(12, 1.0, "Gamma", name = "Ch. 1 Gamma"))
        val names = mapOf(1L to listOf("Ch1.cbz"), 2L to listOf("Ch1.cbz"))
        val review = review(old, targets, fileNames = names)
        val state = review.start()
        state.rows.map { it.target?.id to it.onto } shouldBe listOf(11L to true, 12L to false)
        state.held(review) shouldBe setOf(2L)
        val section = state.rows[1].section
        state.setSection(review, section, moving = true).rows.map { it.onto } shouldBe listOf(true, false)
        state.setMoving(review, setOf(1L, 2L), true).rows.map { it.onto } shouldBe listOf(true, false)
        state.setRows(review, setOf(2L), true).rows.map { it.onto } shouldBe listOf(true, false)
        // Skipping the section never marks it skipped by hand either
        state.setSection(review, section, moving = false).chosen.containsKey(2L) shouldBe false
        // Once 1 stops moving, 2 is a row like any other
        state.setMoving(review, setOf(1L), false).setMoving(review, setOf(2L), true).rows.map { it.onto } shouldBe
            listOf(false, true)
    }

    @Test
    fun `identical Local copies count as in Local, Keep Local by hand as deleted`() {
        val old = listOf(chapter(1, 1.0, "Alpha"), chapter(2, 2.0, "Alpha"), chapter(3, 3.0, "Alpha"))
        val review = review(
            old,
            emptyList(),
            notMoved = NotMovedAction.TO_LOCAL,
            localClashes = mapOf(1L to "Ch1.cbz", 2L to "Ch2.cbz", 3L to "Ch3.cbz"),
        )
        val state = review.start()
            .withLocalDefaults(review, setOf(1L, 2L))
            .setLocal(listOf(2L, 3L), LocalChoice.KEEP_LOCAL)
        state.inLocalByDefault(1L) shouldBe true
        state.inLocalByDefault(2L) shouldBe false
        state.localDrops(review) shouldBe LocalDrops(identical = 1, deleted = 2)
        // Only the default is checked again before the incoming copy is dropped
        review.decide(state).localVerify shouldBe setOf("Ch1.cbz")
    }

    @Test
    fun `identical copies are only read once a Local clash is on screen`() = runBlocking<Unit> {
        var reads = 0
        val review = review(
            listOf(chapter(1, 1.0, "Alpha"), chapter(2, 2.0, "Alpha")),
            listOf(chapter(11, 1.0, "Alpha")),
            notMoved = NotMovedAction.TO_LOCAL,
            localClashes = mapOf(1L to "Ch1.cbz"),
        ).let {
            DownloadReview(
                it.title, it.oldSourceName, it.targetSourceName, it.oldChapters, it.targets, it.targetDownloaded,
                it.options, it.plan, it.notMoved, it.copy, it.position, it.localClashes,
                localIdentical = {
                    reads++
                    setOf(1L)
                },
            )
        }
        val pending = DownloadReviewRequests.Pending(review, CompletableDeferred())
        // 1 moves: no clash shown, nothing read, nothing applied
        pending.applyLocalIdentical() shouldBe false
        reads shouldBe 0
        pending.update { it.setMoving(review, setOf(1L), false) }
        pending.applyLocalIdentical() shouldBe true
        reads shouldBe 1
        pending.state.value.localChoice(1L) shouldBe LocalChoice.KEEP_LOCAL
    }
}
