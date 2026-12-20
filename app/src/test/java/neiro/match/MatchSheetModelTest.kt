package neiro.match

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter

class MatchSheetModelTest {

    private fun chapter(id: Long, number: Double?, vararg groups: String, name: String? = null) =
        Chapter.create().copy(
            id = id,
            number = number?.let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() } ?: Chapter.NAN,
            scanlators = groups.toList(),
            name = name ?: "Ch. ${number?.toLong()}",
            // Site order: newest first
            sourceOrder = 10_000 - id,
        )

    private fun run(from: Int, to: Int, firstId: Long, vararg groups: String) =
        (from..to).map { chapter(firstId + it, it.toDouble(), *groups) }

    /** Old: Alpha 1-40. New: Alpha 1-20, AlphaXYZ 21-30, AlphaABC 31-40, Beta Scans 38-40. */
    private fun threeGroupInput(targetDownloaded: Set<Long> = emptySet()) = MatchInput(
        old = run(1, 40, 0, "Alpha"),
        targets = run(1, 20, 100, "Alpha") + run(21, 30, 100, "AlphaXYZ") + run(31, 40, 100, "AlphaABC") +
            run(38, 40, 200, "Beta Scans"),
        targetDownloaded = targetDownloaded,
    )

    private fun threeGroups() = SeriesSheet(threeGroupInput())

    private fun GroupCard.row(key: String) = rows.single { it.candidate.key == key }

    /** [choices] with [keys] of old group alpha toggled as the sheet does, in row order. */
    private fun SeriesSheet.tick(choices: SheetChoices, vararg keys: String) =
        keys.fold(choices) { acc, key -> toggle(acc, "alpha", key) }

    /** Something on the sheet can change what matches: a group to pick or a Which chapter? card. */
    private fun SeriesSheet.asks(): Boolean =
        state(opening).let { state -> state.cards.any { it.rows.isNotEmpty() } || state.chapters.isNotEmpty() }

    private val SheetState.movePairs: List<Pair<Long, Long>>
        get() = moves.map { it.old.id to it.target.id }

    /** The strip as runs: "own 1-20, alphaxyz 21-30, there 31-35, striped 36-40". */
    private fun GroupCard.strip(): String {
        val names = listOf("own") + rows.map { it.candidate.key }
        val runs = mutableListOf<Triple<String, Int, Int>>()
        blocks.forEach { block ->
            val name = when (val state = block.state) {
                is BlockState.Placed -> names[state.colour]
                BlockState.OnNew -> "there"
                BlockState.Open -> "striped"
            }
            val number = block.chapter.chapterNumber.toInt()
            val last = runs.lastOrNull()
            if (last != null && last.first == name) {
                runs[runs.lastIndex] = last.copy(third = number)
            } else {
                runs += Triple(name, number, number)
            }
        }
        return runs.joinToString(", ") { (name, from, to) -> "$name $from-$to" }
    }

    @Test
    fun `groups named like the old one that fill every gap together are ticked, and fill the strip`() {
        val sheet = threeGroups()
        val choices = sheet.opening
        choices.ticked shouldBe mapOf("alpha" to listOf("alphaxyz", "alphaabc"))
        val card = sheet.state(choices).cards.single()
        // Rows follow the strip: AlphaXYZ fills 21-30, AlphaABC 31-40; Beta Scans fills nothing below them
        card.rows.map { it.candidate.key } shouldBe listOf("alphaxyz", "alphaabc", "beta scans")
        card.strip() shouldBe "own 1-20, alphaxyz 21-30, alphaabc 31-40"
        card.row("beta scans").fills shouldBe 0
        card.row("beta scans").enabled shouldBe false
        card.placed shouldBe 40
        sheet.state(choices).moves.size shouldBe 40
    }

    @Test
    fun `unticking leaves those blocks striped, and each row counts what it would fill below the ticked ones above`() {
        val sheet = threeGroups()
        val choices = sheet.tick(sheet.opening, "alphaabc")
        val state = sheet.state(choices)
        val card = state.cards.single()
        card.strip() shouldBe "own 1-20, alphaxyz 21-30, striped 31-40"
        state.moves.size shouldBe 30
        card.row("alphaxyz").fills shouldBe 10
        card.row("alphaabc").fills shouldBe 10
        card.row("alphaabc").ticked shouldBe false
        card.row("beta scans").fills shouldBe 3
        card.rows.all { it.enabled } shouldBe true
    }

    @Test
    fun `the higher row wins a chapter both ticked groups have`() {
        val sheet = threeGroups()
        val choices = sheet.tick(SheetChoices(), "beta scans", "alphaabc")
        val state = sheet.state(choices)
        val card = state.cards.single()
        card.strip() shouldBe "own 1-20, striped 21-30, alphaabc 31-40"
        card.row("beta scans").fills shouldBe 0
        // Ticked, it can still be unticked
        card.row("beta scans").enabled shouldBe true
        // Only Beta Scans ticked: it fills its three
        val beta = sheet.state(sheet.tick(SheetChoices(), "beta scans")).cards.single()
        beta.strip() shouldBe "own 1-20, striped 21-37, beta scans 38-40"
        beta.row("alphaxyz").fills shouldBe 10
    }

    @Test
    fun `Match does what the sheet shows`() {
        val sheet = threeGroups()
        val choices = sheet.tick(SheetChoices(), "beta scans", "alphaxyz")
        val decided = sheet.decide(choices)
        decided.moves.map { it.old.id to it.target.id } shouldBe sheet.state(choices).movePairs
        decided.moves.size shouldBe 33
    }

    @Test
    fun `ticks are kept in the order shown, and Match tries them in that order`() {
        val sheet = threeGroups()
        // Ticked bottom row first: kept as the rows show them
        sheet.tick(SheetChoices(), "beta scans", "alphaabc").ticked shouldBe
            mapOf("alpha" to listOf("alphaabc", "beta scans"))
        // Kept choices are tried in their order, whatever the rows say
        val again = threeGroups()
        val abcFirst = SheetChoices(ticked = mapOf("alpha" to listOf("alphaabc", "beta scans")))
        val betaFirst = SheetChoices(ticked = mapOf("alpha" to listOf("beta scans", "alphaabc")))
        val chapter38 = 38L
        again.decide(abcFirst).moves.single { it.old.id == chapter38 }.target.scanlators shouldBe listOf("AlphaABC")
        again.decide(betaFirst).moves.single { it.old.id == chapter38 }.target.scanlators shouldBe listOf("Beta Scans")
    }

    @Test
    fun `rows keep their place while they're ticked`() {
        val sheet = threeGroups()
        val order = listOf("alphaxyz", "alphaabc", "beta scans")
        listOf(
            SheetChoices(),
            sheet.opening,
            sheet.tick(SheetChoices(), "beta scans"),
            sheet.tick(SheetChoices(), "beta scans", "alphaabc"),
        ).forEach { choices ->
            sheet.state(choices).cards.single().rows.map { it.candidate.key } shouldBe order
        }
    }

    @Test
    fun `a row filling nothing with the opening choices goes last`() {
        // AlphaXYZ 3-6 and AlphaABC 7-10 are ticked; Beta 3-4 starts with AlphaXYZ but fills nothing below it
        val sheet = SeriesSheet(
            MatchInput(
                run(1, 10, 0, "Alpha"),
                run(1, 2, 100, "Alpha") + run(3, 6, 100, "AlphaXYZ") + run(7, 10, 100, "AlphaABC") +
                    run(3, 4, 200, "Beta"),
            ),
        )
        val card = sheet.state(sheet.opening).cards.single()
        card.rows.map { it.candidate.key } shouldBe listOf("alphaxyz", "alphaabc", "beta")
        card.rows.map { it.fills } shouldBe listOf(4, 4, 0)
        // Unticking AlphaXYZ lets Beta fill its two, in place
        val untick = sheet.state(sheet.tick(sheet.opening, "alphaxyz")).cards.single()
        untick.rows.map { it.candidate.key } shouldBe listOf("alphaxyz", "alphaabc", "beta")
        untick.row("beta").fills shouldBe 2
        untick.strip() shouldBe "own 1-2, striped 3-6, alphaabc 7-10"
    }

    @Test
    fun `the row starting further left wins over one named alike, on the sheet and on Match`() {
        // Gamma has 3-10, AlphaXYZ 6-10: the matcher ranks AlphaXYZ first, the strip Gamma
        val sheet = SeriesSheet(
            MatchInput(
                run(1, 10, 0, "Alpha"),
                run(1, 2, 100, "Alpha") + run(3, 10, 100, "Gamma") + run(6, 10, 200, "AlphaXYZ"),
            ),
        )
        sheet.prompts.single().candidates.first().key shouldBe "alphaxyz"
        sheet.opening.ticked shouldBe mapOf("alpha" to listOf("gamma"))
        val both = sheet.tick(sheet.opening, "alphaxyz")
        val state = sheet.state(both)
        val card = state.cards.single()
        card.rows.map { it.candidate.key } shouldBe listOf("gamma", "alphaxyz")
        card.strip() shouldBe "own 1-2, gamma 3-10"
        card.row("alphaxyz").fills shouldBe 0
        val decided = sheet.decide(both)
        decided.moves.map { it.old.id to it.target.id } shouldBe state.movePairs
        decided.moves.filter { it.old.chapterNumber >= 3 }.all { "Gamma" in it.target.scanlators } shouldBe true
        // Gamma alone ticked: AlphaXYZ would add nothing, so it can't be ticked
        sheet.state(sheet.opening).cards.single().row("alphaxyz").enabled shouldBe false
    }

    @Test
    fun `one group with every gap is ticked, nothing otherwise`() {
        val one = SeriesSheet(
            MatchInput(run(1, 4, 0, "Alpha"), run(1, 2, 100, "Alpha") + run(3, 4, 100, "AlphaXYZ")),
        )
        one.opening.ticked shouldBe mapOf("alpha" to listOf("alphaxyz"))

        val split = SeriesSheet(
            MatchInput(
                run(1, 4, 0, "Alpha"),
                run(1, 2, 100, "Alpha") + run(3, 3, 100, "Beta") + run(4, 4, 100, "Gamma"),
            ),
        )
        split.opening shouldBe SheetChoices()
        split.state(SheetChoices()).cards.single().strip() shouldBe "own 1-2, striped 3-4"
    }

    @Test
    fun `a group that has every gap but fills none isn't ticked, and there is nothing to ask`() {
        // Beta's chapter 3 goes to the old Beta download; old Alpha's 3 has nowhere to go
        val sheet = SeriesSheet(
            MatchInput(
                listOf(chapter(1, 3.0, "Beta"), chapter(2, 3.0, "Alpha")),
                listOf(chapter(101, 3.0, "Beta")),
            ),
        )
        sheet.prompts.single().coversAll shouldBe "beta"
        sheet.opening shouldBe SheetChoices()
        sheet.asks() shouldBe false
    }

    @Test
    fun `overlapping groups named alike aren't ticked`() {
        val sheet = SeriesSheet(
            MatchInput(
                run(1, 4, 0, "Alpha"),
                run(1, 2, 100, "Alpha") + run(3, 4, 100, "AlphaXYZ") + run(4, 4, 200, "AlphaABC"),
            ),
        )
        // AlphaXYZ has both gaps on its own
        sheet.opening.ticked shouldBe mapOf("alpha" to listOf("alphaxyz"))
        // Together they fill 3-5, but both have 4
        val overlap = SeriesSheet(
            MatchInput(
                run(1, 5, 0, "Alpha"),
                run(1, 2, 100, "Alpha") + run(3, 4, 100, "AlphaXYZ") + run(4, 5, 200, "AlphaABC"),
            ),
        )
        overlap.opening shouldBe SheetChoices()
    }

    @Test
    fun `rows whose chapters are all downloaded already ask nothing`() {
        // Downloaded there: Alpha 1-20, AlphaXYZ 21-37, Beta Scans 38-40
        val first = threeGroupInput()
        val downloaded = first.targets.filter {
            val number = it.chapterNumber
            ("Alpha" in it.scanlators && number <= 20) || ("AlphaXYZ" in it.scanlators) ||
                ("AlphaABC" in it.scanlators && number < 38) || ("Beta Scans" in it.scanlators)
        }.mapTo(HashSet()) { it.id }
        val sheet = SeriesSheet(threeGroupInput(targetDownloaded = downloaded))
        sheet.asks() shouldBe false
        sheet.decide(SheetChoices()).moves shouldBe emptyList()
        sheet.decide(SheetChoices()).onNew.size shouldBe 40
    }

    @Test
    fun `chapters already downloaded show as their own blocks, not as gaps`() {
        // Alpha 1-20 and AlphaXYZ 21-30 are downloaded there; only 31-40 can still move
        val input = threeGroupInput()
        val downloaded = input.targets.filter { it.chapterNumber <= 30 }.mapTo(HashSet()) { it.id }
        val sheet = SeriesSheet(threeGroupInput(targetDownloaded = downloaded))
        sheet.asks() shouldBe true
        sheet.opening.ticked shouldBe mapOf("alpha" to listOf("alphaabc"))
        val card = sheet.state(sheet.opening).cards.single()
        card.strip() shouldBe "there 1-30, alphaabc 31-40"
        card.onNew shouldBe 30
        card.placed shouldBe 10
        // Unticked, those ten are gaps; the thirty stay as they are
        sheet.state(SheetChoices()).cards.single().strip() shouldBe "there 1-30, striped 31-40"
    }

    @Test
    fun `an upload credited to the old group and another is the old group's own`() {
        // Alpha & Beta uploaded 1-2, Beta alone 3-4
        val sheet = SeriesSheet(
            MatchInput(
                run(1, 4, 0, "Alpha"),
                run(1, 2, 100, "Alpha", "Beta") + run(3, 4, 100, "Beta"),
            ),
        )
        val card = sheet.state(sheet.opening).cards.single()
        card.rows.map { it.candidate.key } shouldBe listOf("beta")
        card.strip() shouldBe "own 1-2, beta 3-4"
        card.row("beta").fills shouldBe 2
    }

    @Test
    fun `a Which chapter case shows as a card and a pick counts toward Match`() {
        val old = listOf(chapter(1, 1.0, "Alpha"), chapter(2, null, "Alpha", name = "Side Story - Beach"))
        val targets = listOf(
            chapter(101, 1.0, "Alpha"),
            chapter(102, null, "Alpha", name = "Side Story - Beach Episode"),
            chapter(103, null, "Alpha", name = "Extra 2"),
        )
        val sheet = SeriesSheet(MatchInput(old, targets))
        sheet.asks() shouldBe true
        sheet.opening shouldBe SheetChoices()
        val state = sheet.state(SheetChoices())
        state.cards.single().rows shouldBe emptyList()
        state.chapters.single().question.old.id shouldBe 2L
        state.chapters.single().selected shouldBe null
        state.moves.size shouldBe 1
        sheet.state(SheetChoices().pick(2, 102)).moves.size shouldBe 2
        sheet.state(SheetChoices().pick(2, 102)).chapters.single().selected shouldBe 102L
        sheet.state(SheetChoices().pick(2, 102).pick(2, null)).moves.size shouldBe 1
    }

    @Test
    fun `a Which chapter card shows its pick while Match takes it, also when another card picks its number`() {
        // Two unnumbered rows; the series has two uploads of chapter 5 and two side chapters
        val old = listOf(
            chapter(1, null, "Alpha", name = "Omake"),
            chapter(2, null, "Alpha", name = "Bonus"),
        )
        val targets = listOf(
            chapter(101, null, "Alpha", name = "Omake Extra"),
            chapter(102, null, "Alpha", name = "Bonus Chapter"),
            chapter(105, 5.0, "Alpha", name = "Ch. 5"),
            chapter(205, 5.0, "Beta", name = "Ch. 5"),
        )
        val sheet = SeriesSheet(MatchInput(old, targets))
        // The first picks one chapter 5 (under More), the second the other upload of 5
        val choices = SheetChoices().pick(1, 105).pick(2, 205)
        val state = sheet.state(choices)
        state.movePairs.toSet() shouldBe setOf(1L to 105L, 2L to 205L)
        val (first, second) = state.chapters
        first.selected shouldBe 105L
        second.selected shouldBe 205L
        // Each still lists its own pick, and not the other card's
        first.all.map { it.id }.contains(105L) shouldBe true
        first.all.map { it.id }.contains(205L) shouldBe false
        first.shown.map { it.id }.contains(105L) shouldBe true
        second.all.map { it.id }.contains(205L) shouldBe true
        // Whatever the cards select is what Match takes
        state.chapters.associate { it.question.old.id to it.selected } shouldBe
            state.movePairs.toMap().mapValues { (_, target) -> target as Long? }
    }

    @Test
    fun `a clean match shows its strip, filled, with no groups to pick`() {
        val sheet = SeriesSheet(MatchInput(run(1, 3, 0, "Alpha"), run(1, 3, 100, "Alpha")))
        val state = sheet.state(sheet.opening)
        state.cards.single().strip() shouldBe "own 1-3"
        state.cards.single().rows shouldBe emptyList()
        state.chapters shouldBe emptyList()
        state.moves.size shouldBe 3
    }

    @Test
    fun `a group whose uploads are all downloaded already shows outlined, offers nothing and matches nothing`() {
        val targets = run(1, 2, 100, "Alpha") + run(3, 4, 100, "AlphaXYZ")
        val sheet = SeriesSheet(
            MatchInput(run(1, 4, 0, "Alpha"), targets, targetDownloaded = targets.mapTo(HashSet()) { it.id }),
        )
        sheet.opening shouldBe SheetChoices()
        val card = sheet.state(sheet.opening).cards.single()
        card.rows shouldBe emptyList()
        card.strip() shouldBe "there 1-4"
        sheet.state(sheet.opening).moves shouldBe emptyList()
    }

    @Test
    fun `a card per old group, in list order, each with only its own gaps`() {
        val old = run(1, 4, 0, "Alpha") + run(5, 6, 0, "Beta")
        val targets = run(1, 2, 100, "Alpha") + run(3, 4, 100, "AlphaXYZ") + run(5, 6, 100, "Beta")
        val sheet = SeriesSheet(MatchInput(old, targets))
        val state = sheet.state(sheet.opening)
        state.cards.map { it.key } shouldBe listOf("alpha", "beta")
        state.cards[0].rows.map { it.candidate.key } shouldBe listOf("alphaxyz")
        state.cards[1].rows shouldBe emptyList()
        state.cards[1].strip() shouldBe "own 5-6"
        state.moves.size shouldBe 6
    }

    @Test
    fun `Match all takes every group a card offers and leaves each Which chapter card alone`() {
        val sheet = threeGroups()
        // Opening: AlphaXYZ and AlphaABC fill 21-40 (named alike); Match all leaves nothing striped
        val all = sheet.state(sheet.acceptAll)
        all.movePairs.size shouldBe 40
        all.cards.single().blocks.none { it.state == BlockState.Open } shouldBe true
        sheet.allMoves.map { it.old.id to it.target.id } shouldBe all.movePairs
        // A Which chapter? card is never picked: its row stays unmatched
        val omake = chapter(1, null, "Alpha", name = "Omake")
        val bonus = chapter(101, null, "Alpha", name = "Bonus")
        val extra = chapter(102, null, "Alpha", name = "Extra")
        val asking = SeriesSheet(MatchInput(old = listOf(omake), targets = listOf(bonus, extra)))
        asking.state(asking.opening).chapters.single().shown.isNotEmpty() shouldBe true
        asking.acceptAll.picks shouldBe emptyMap()
        asking.allMoves shouldBe emptyList()
        // A pick made on the sheet is the user's own; Match all still doesn't send it
        val picked = asking.opening.pick(1L, bonus.id)
        asking.state(picked).movePairs shouldBe listOf(1L to bonus.id)
        asking.allDiffers(asking.state(picked).moves) shouldBe true
    }

    @Test
    fun `Match all shows only when it sends something other than Match N`() {
        // Every group already ticked by the opening: Match all sends the same, one button
        val clean = SeriesSheet(MatchInput(run(1, 3, 0, "Alpha"), run(1, 3, 100, "Alpha")))
        clean.allDiffers(clean.state(clean.opening).moves) shouldBe false
        val sheet = threeGroups()
        sheet.allDiffers(sheet.state(sheet.opening).moves) shouldBe false
        // A group unticked: Match all would fill it, so both buttons
        val key = sheet.opening.ticked.keys.first()
        val unticked = sheet.toggle(sheet.opening, key, sheet.opening.ticked.getValue(key).first())
        sheet.allDiffers(sheet.state(unticked).moves) shouldBe true
        // A card with only a Which chapter? question and nothing picked: both send nothing
        val omake = chapter(1, null, "Alpha", name = "Omake")
        val asking = SeriesSheet(
            MatchInput(old = listOf(omake), targets = listOf(chapter(101, null, "Alpha", name = "Bonus"))),
        )
        asking.allDiffers(asking.state(asking.opening).moves) shouldBe false
    }
}
