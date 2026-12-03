package neiro.migration

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter

class DownloadMatcherTest {

    private fun chapter(
        id: Long,
        number: Double,
        scanlator: String? = null,
        name: String = "Ch. $number",
        order: Long = id,
    ) = Chapter.create().copy(id = id, chapterNumber = number, scanlator = scanlator, name = name, sourceOrder = order)

    private fun plan(
        old: List<Chapter>,
        targets: List<Chapter>,
        downloaded: Set<Long> = emptySet(),
        options: MatchOptions = MatchOptions(),
    ) = DownloadMatcher.plan(old, targets, downloaded, options)

    @Test
    fun `same number and same group match and are checked`() {
        val rows = plan(listOf(chapter(1, 1.0, "Alpha")), listOf(chapter(11, 1.0, " alpha ")))
        rows.single().target?.id shouldBe 11
        rows.single().status shouldBe MoveStatus.MATCHED
        rows.single().checked shouldBe true
        DownloadMatcher.needsReview(rows) shouldBe false
    }

    @Test
    fun `no group on both sides is the same group`() {
        val rows = plan(listOf(chapter(1, 1.0, null)), listOf(chapter(11, 1.0, " ")))
        rows.single().status shouldBe MoveStatus.MATCHED
    }

    @Test
    fun `another group's upload is offered unchecked, preferred group first`() {
        val rows = plan(
            listOf(chapter(1, 1.0, "Alpha")),
            listOf(chapter(11, 1.0, "Beta", order = 0), chapter(12, 1.0, "Gamma", order = 1)),
            options = MatchOptions(preferredGroups = listOf("gamma")),
        )
        rows.single().target?.id shouldBe 12
        rows.single().status shouldBe MoveStatus.OTHER_GROUP
        rows.single().checked shouldBe false
        DownloadMatcher.needsReview(rows) shouldBe true
    }

    @Test
    fun `allow any group checks other-group rows`() {
        val rows = plan(
            listOf(chapter(1, 1.0, "Alpha")),
            listOf(chapter(11, 1.0, "Beta")),
            options = MatchOptions(allowAnyGroup = true),
        )
        rows.single().checked shouldBe true
        DownloadMatcher.needsReview(rows) shouldBe false
    }

    @Test
    fun `a group mapping makes differently spelled groups the same`() {
        val old = listOf(chapter(1, 1.0, "Alpha"), chapter(2, 2.0, null))
        val targets = listOf(chapter(11, 1.0, "Alpha Scans"), chapter(12, 2.0, "Beta"))
        val mapping = mapOf("alpha" to "alpha scans", "" to "beta")
        val rows = plan(old, targets, options = MatchOptions(groupMapping = mapping))
        rows.map { it.status } shouldBe listOf(MoveStatus.MATCHED, MoveStatus.MATCHED)
    }

    @Test
    fun `several same-group uploads take the first in site order`() {
        val rows = plan(
            listOf(chapter(1, 5.0, "Alpha")),
            listOf(chapter(12, 5.0, "Alpha", order = 1), chapter(11, 5.0, "Alpha", order = 3)),
        )
        rows.single().target?.id shouldBe 12
        rows.single().status shouldBe MoveStatus.MATCHED
    }

    @Test
    fun `several same-group uploads of a number pair up by name, else go to review`() {
        val old = listOf(
            chapter(1, 1.0, "Alpha", name = "Vol.2 Ch.1"),
            chapter(2, 1.0, "Alpha", name = "Vol.1 Ch.1"),
        )
        val targets = listOf(
            chapter(11, 1.0, "Alpha", name = "Vol.1 Ch.1"),
            chapter(12, 1.0, "Alpha", name = " vol.2  ch.1"),
        )
        val byName = plan(old, targets)
        byName.map { it.target?.id } shouldBe listOf(12L, 11L)
        byName.all { it.checked && it.status == MoveStatus.MATCHED } shouldBe true

        val noName = plan(listOf(chapter(1, 1.0, "Alpha", name = "Chapter 1")), targets)
        noName.single().target?.id shouldBe 11
        noName.single().status shouldBe MoveStatus.AMBIGUOUS
        noName.single().checked shouldBe false
        DownloadMatcher.needsReview(noName) shouldBe true
    }

    @Test
    fun `a downloaded target is unchecked, a free same-group upload is preferred`() {
        val downloadedOnly = plan(listOf(chapter(1, 1.0)), listOf(chapter(11, 1.0)), downloaded = setOf(11))
        downloadedOnly.single().status shouldBe MoveStatus.TARGET_DOWNLOADED
        downloadedOnly.single().checked shouldBe false

        val withFree = plan(
            listOf(chapter(1, 1.0)),
            listOf(chapter(11, 1.0, order = 0), chapter(12, 1.0, order = 1)),
            downloaded = setOf(11),
        )
        withFree.single().target?.id shouldBe 12
        withFree.single().checked shouldBe true
    }

    @Test
    fun `a downloaded other-group upload loses to a free one, even a less preferred one`() {
        val rows = plan(
            listOf(chapter(1, 1.0, "Alpha")),
            listOf(chapter(11, 1.0, "Beta", order = 0), chapter(12, 1.0, "Gamma", order = 1)),
            downloaded = setOf(11),
            options = MatchOptions(preferredGroups = listOf("beta", "gamma")),
        )
        rows.single().target?.id shouldBe 12
        rows.single().status shouldBe MoveStatus.OTHER_GROUP
    }

    @Test
    fun `allow any group leaves a downloaded other-group target unticked`() {
        val rows = plan(
            listOf(chapter(1, 1.0, "Alpha")),
            listOf(chapter(11, 1.0, "Beta")),
            downloaded = setOf(11),
            options = MatchOptions(allowAnyGroup = true),
        )
        rows.single().target?.id shouldBe 11
        rows.single().status shouldBe MoveStatus.TARGET_DOWNLOADED
        rows.single().checked shouldBe false
    }

    @Test
    fun `a group can be mapped to no group`() {
        val rows = plan(
            listOf(chapter(1, 1.0, "Alpha")),
            listOf(chapter(11, 1.0, null)),
            options = MatchOptions(groupMapping = mapOf("alpha" to DownloadMatcher.NO_GROUP)),
        )
        rows.single().status shouldBe MoveStatus.MATCHED
        rows.single().checked shouldBe true
    }

    @Test
    fun `missing numbers have no match, never a neighbour by position`() {
        val rows = plan(listOf(chapter(1, 3.0)), listOf(chapter(11, 2.0), chapter(12, 4.0)))
        rows.single().target shouldBe null
        rows.single().status shouldBe MoveStatus.NO_MATCH
        rows.single().checked shouldBe false
    }

    @Test
    fun `unrecognised numbers match by normalised name`() {
        val old = listOf(chapter(1, -1.0, name = "Extra:  The Beach"))
        val rows = plan(old, listOf(chapter(11, -1.0, name = "Oneshot"), chapter(12, -1.0, name = "extra: the beach ")))
        rows.single().target?.id shouldBe 12
        plan(old, listOf(chapter(11, -1.0, name = "Oneshot"))).single().target shouldBe null
    }

    @Test
    fun `a recognised number never matches an unrecognised one`() {
        val rows = plan(listOf(chapter(1, 1.0, name = "Ch. 1")), listOf(chapter(11, -1.0, name = "Ch. 1")))
        rows.single().target shouldBe null
    }

    @Test
    fun `each target is used once, same group first`() {
        // The old other-group re-upload comes first but the same-group one gets the target
        val old = listOf(chapter(1, 1.0, "Beta", order = 0), chapter(2, 1.0, "Alpha", order = 1))
        val rows = plan(old, listOf(chapter(11, 1.0, "Alpha")))
        rows[0].target shouldBe null
        rows[1].target?.id shouldBe 11
        rows[1].status shouldBe MoveStatus.MATCHED
    }

    @Test
    fun `a picked row is checked unless it would replace a download`() {
        val old = chapter(1, 1.0, "Alpha")
        val free = DownloadMatcher.row(old, chapter(11, 2.0, "Beta"), emptySet(), emptyMap())
        free.checked shouldBe true
        free.status shouldBe MoveStatus.OTHER_GROUP
        val downloaded = DownloadMatcher.row(old, chapter(11, 2.0, "Beta"), setOf(11L), emptyMap())
        downloaded.status shouldBe MoveStatus.TARGET_DOWNLOADED
        downloaded.checked shouldBe false
        DownloadMatcher.row(old, null, emptySet(), emptyMap()).status shouldBe MoveStatus.NO_MATCH
    }

    @Test
    fun `a picked row follows the group mapping`() {
        val row = DownloadMatcher.row(
            chapter(1, 1.0, "Alpha"),
            chapter(11, 1.0, "Alpha Scans"),
            emptySet(),
            mapOf("alpha" to "alpha scans"),
        )
        row.sameGroup shouldBe true
        row.status shouldBe MoveStatus.MATCHED
    }

    @Test
    fun `replanning keeps a manual pick while its target is free`() {
        val old = listOf(chapter(1, 1.0, "Alpha"), chapter(2, 2.0, "Alpha"))
        val targets = listOf(chapter(11, 1.0, "Beta"), chapter(12, 2.0, "Beta"), chapter(13, 3.0, "Beta"))
        val review = DownloadReview(
            targetTitle = "",
            oldSourceName = "",
            targetSourceName = "",
            oldChapters = old,
            targets = targets,
            targetDownloaded = emptySet(),
            options = MatchOptions(),
            plan = plan(old, targets),
            leftovers = OldDownloadsAction.KEEP,
            copy = false,
            inRun = false,
        )
        val picked = ReviewState(review.plan, review.options).pick(review, 0, targets[2])
        val replanned = picked.replan(review, MatchOptions(allowAnyGroup = true))
        replanned.rows.map { it.target?.id } shouldBe listOf(13L, 12L)
        replanned.rows.map { it.checked } shouldBe listOf(true, true)
        replanned.picks shouldBe mapOf(1L to 13L)
    }

    private fun review(old: List<Chapter>, targets: List<Chapter>, downloaded: Set<Long> = emptySet()) =
        DownloadReview(
            targetTitle = "",
            oldSourceName = "",
            targetSourceName = "",
            oldChapters = old,
            targets = targets,
            targetDownloaded = downloaded,
            options = MatchOptions(),
            plan = plan(old, targets, downloaded),
            leftovers = OldDownloadsAction.KEEP,
            copy = false,
            inRun = false,
        )

    @Test
    fun `a language tag on one side only is the same group`() {
        val old = listOf(chapter(1, 1.0, "[en] Alpha"), chapter(2, 2.0, "Beta"), chapter(3, 3.0, "[pt-BR]Gamma"))
        val targets = listOf(chapter(11, 1.0, "Alpha"), chapter(12, 2.0, "[es-419] Beta"), chapter(13, 3.0, "gamma"))
        plan(old, targets).map { it.status } shouldBe List(3) { MoveStatus.MATCHED }
        val regions = listOf(chapter(4, 4.0, "[es-la] Delta"), chapter(5, 5.0, "[zh-hk] Epsilon"))
        plan(regions, listOf(chapter(14, 4.0, "Delta"), chapter(15, 5.0, "Epsilon")))
            .map { it.status } shouldBe List(2) { MoveStatus.MATCHED }
    }

    @Test
    fun `different language tags are different groups`() {
        val rows = plan(listOf(chapter(1, 1.0, "[en] Alpha")), listOf(chapter(11, 1.0, "[es] Alpha")))
        rows.single().status shouldBe MoveStatus.OTHER_GROUP
        rows.single().checked shouldBe false
        plan(listOf(chapter(1, 1.0, "[en] Alpha")), listOf(chapter(11, 1.0, "[EN] alpha")))
            .single().status shouldBe MoveStatus.MATCHED
    }

    @Test
    fun `only a language code counts as a tag`() {
        // Three letters, a longer name, or a tag after the name are part of the group
        plan(listOf(chapter(1, 1.0, "[GTO] Scans")), listOf(chapter(11, 1.0, "Scans")))
            .single().status shouldBe MoveStatus.OTHER_GROUP
        plan(listOf(chapter(1, 1.0, "[Alpha Scans] Beta")), listOf(chapter(11, 1.0, "Beta")))
            .single().status shouldBe MoveStatus.OTHER_GROUP
        plan(listOf(chapter(1, 1.0, "Alpha [en]")), listOf(chapter(11, 1.0, "Alpha")))
            .single().status shouldBe MoveStatus.OTHER_GROUP
        plan(listOf(chapter(1, 1.0, "[en]")), listOf(chapter(11, 1.0, null)))
            .single().status shouldBe MoveStatus.OTHER_GROUP
    }

    @Test
    fun `group keys keep the language tag for the mapping editor`() {
        DownloadMatcher.groupKey(chapter(1, 1.0, "[en] Alpha")) shouldBe "[en] alpha"
        DownloadMatcher.groupKey(chapter(2, 1.0, "[es] Alpha")) shouldBe "[es] alpha"
        val rows = plan(
            listOf(chapter(1, 1.0, "[en] Alpha")),
            listOf(chapter(11, 1.0, "[es] Alpha")),
            options = MatchOptions(groupMapping = mapOf("[en] alpha" to "[es] alpha")),
        )
        rows.single().status shouldBe MoveStatus.MATCHED
    }

    @Test
    fun `an other-group candidate with the same name wins over preferred groups`() {
        val rows = plan(
            listOf(chapter(1, 1.0, "Alpha", name = "Ch. 1 - The Start")),
            listOf(
                chapter(11, 1.0, "Beta", name = "Chapter 1", order = 0),
                chapter(12, 1.0, "Gamma", name = "Chapter 1", order = 1),
                chapter(13, 1.0, "Delta", name = "ch. 1 -  the start", order = 2),
            ),
            options = MatchOptions(preferredGroups = listOf("gamma")),
        )
        rows.single().target?.id shouldBe 13
    }

    @Test
    fun `every row sharing several same-group uploads is ambiguous`() {
        val old = listOf(chapter(1, 5.0, "Alpha", name = "Part A"), chapter(2, 5.0, "Alpha", name = "Part B"))
        val targets = listOf(chapter(11, 5.0, "Alpha", name = "5a"), chapter(12, 5.0, "Alpha", name = "5b"))
        val rows = plan(old, targets)
        rows.map { it.target?.id } shouldBe listOf(11L, 12L)
        rows.map { it.status } shouldBe List(2) { MoveStatus.AMBIGUOUS }
        rows.none { it.checked } shouldBe true
    }

    @Test
    fun `picking another group's chapter ticks the row`() {
        val old = listOf(chapter(1, 1.0, "Alpha"))
        val targets = listOf(chapter(11, 1.0, "Beta"), chapter(12, 1.0, "Gamma"))
        val review = review(old, targets)
        review.plan.single().checked shouldBe false
        val picked = ReviewState(review.plan, review.options).pick(review, 0, targets[1])
        picked.rows.single().target?.id shouldBe 12
        picked.rows.single().checked shouldBe true

        val downloaded = review(old, targets, downloaded = setOf(12))
        ReviewState(downloaded.plan, downloaded.options).pick(downloaded, 0, targets[1]).rows.single().checked shouldBe
            false
    }

    @Test
    fun `picking a target another row picked takes it from that row for good`() {
        val old = listOf(chapter(1, 1.0, "Alpha"), chapter(2, 2.0, "Alpha"))
        val targets = listOf(chapter(11, 1.0, "Beta"), chapter(12, 2.0, "Beta"), chapter(13, 3.0, "Beta"))
        val review = review(old, targets)
        val state = ReviewState(review.plan, review.options)
            .pick(review, 0, targets[2])
            .pick(review, 1, targets[2])
        state.picks shouldBe mapOf(2L to 13L)
        state.rows.map { it.checked } shouldBe listOf(false, true)
        val replanned = state.replan(review, MatchOptions(allowAnyGroup = true))
        replanned.rows.map { it.target?.id } shouldBe listOf(11L, 13L)
    }

    @Test
    fun `an untagged group with uploads in several languages is ambiguous`() {
        val rows = plan(
            listOf(chapter(1, 1.0, "Alpha", name = "Chapter 1")),
            listOf(
                chapter(11, 1.0, "[es] Alpha", name = "Chapter 1", order = 0),
                chapter(12, 1.0, "[en] Alpha", name = "Chapter 1", order = 1),
            ),
        )
        rows.single().status shouldBe MoveStatus.AMBIGUOUS
        rows.single().checked shouldBe false
        DownloadMatcher.needsReview(rows) shouldBe true
    }

    @Test
    fun `a tagged group or an untagged upload of its own picks without asking`() {
        val targets = listOf(
            chapter(11, 1.0, "[es] Alpha", name = "Chapter 1", order = 0),
            chapter(12, 1.0, "[en] Alpha", name = "Chapter 1", order = 1),
            chapter(13, 1.0, "Alpha", name = "Chapter 1", order = 2),
        )
        val tagged = plan(listOf(chapter(1, 1.0, "[en] Alpha", name = "Chapter 1")), targets).single()
        tagged.target?.id shouldBe 12
        tagged.status shouldBe MoveStatus.MATCHED
        val untagged = plan(listOf(chapter(1, 1.0, "Alpha", name = "Chapter 1")), targets).single()
        untagged.target?.id shouldBe 13
        untagged.status shouldBe MoveStatus.MATCHED
    }
}
