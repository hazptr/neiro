package neiro.match

import io.kotest.matchers.shouldBe
import mihon.core.common.MangaOrdinal
import neiro.downloads.ChapterIdentity
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter

class DownloadMatcherTest {

    private fun chapter(
        id: Long,
        number: Double?,
        vararg groups: String,
        name: String = "Ch. ${number?.let(::numberText)}",
        order: Long = id,
        volume: String? = null,
        language: String? = null,
        numberText: String? = null,
    ) = Chapter.create().copy(
        id = id,
        number = (numberText ?: number?.let(::numberText))?.let(MangaOrdinal::parse),
        scanlators = groups.toList(),
        name = name,
        sourceOrder = order,
        volume = volume?.let(MangaOrdinal::parse),
        language = language,
    )

    private fun numberText(number: Double) = if (number % 1.0 == 0.0) number.toLong().toString() else number.toString()

    /** Chapters [from]..[to] by [groups], ids from [firstId]. */
    private fun run(from: Int, to: Int, firstId: Long, vararg groups: String) =
        (from..to).map { chapter(firstId + it, it.toDouble(), *groups) }

    private fun input(
        old: List<Chapter>,
        targets: List<Chapter>,
        downloaded: Set<Long> = emptySet(),
        preferred: List<String> = emptyList(),
        targetLanguage: String? = null,
    ) = MatchInput(old, targets, downloaded, preferred, "Old Source", targetLanguage)

    private fun match(
        old: List<Chapter>,
        targets: List<Chapter>,
        answers: GroupAnswers = GroupAnswers(),
        downloaded: Set<Long> = emptySet(),
        preferred: List<String> = emptyList(),
        targetLanguage: String? = null,
    ) = DownloadMatcher.match(input(old, targets, downloaded, preferred, targetLanguage), answers)

    private fun questions(
        match: DownloadMatch,
        targets: List<Chapter>,
        downloaded: Set<Long> = emptySet(),
        answers: GroupAnswers = GroupAnswers(),
    ) = DownloadMatcher.chapterQuestions(input(match.old, targets, downloaded), match, answers)

    private fun DownloadMatch.targetOf(old: Chapter): Long? = (outcomes[old.id] as? MatchOutcome.Move)?.target?.id

    private fun DownloadMatch.reasonOf(old: Chapter): StayReason? = (outcomes[old.id] as? MatchOutcome.Stay)?.reason

    private fun prompt(match: DownloadMatch, targets: List<Chapter>, answers: GroupAnswers = GroupAnswers()) =
        DownloadMatcher.groupPrompt(input(match.old, targets), match, answers)

    @Test
    fun `same number and same group move without a question`() {
        val old = listOf(chapter(1, 1.0, "Alpha"))
        val targets = listOf(chapter(11, 1.0, " alpha "))
        val match = match(old, targets)
        match.targetOf(old[0]) shouldBe 11
        prompt(match, targets) shouldBe null
        questions(match, targets) shouldBe emptyList()
    }

    @Test
    fun `a group that changes name partway asks only about the chapters it lost, and keeps the rest`() {
        // Old: all Alpha. New: 1-20 Alpha, 21-40 AlphaXYZ
        val old = run(1, 40, 0, "Alpha")
        val targets = run(1, 20, 100, "Alpha") + run(21, 40, 100, "AlphaXYZ")
        val first = match(old, targets)
        old.take(20).all { first.targetOf(it) == it.id + 100 } shouldBe true
        old.drop(20).all { first.reasonOf(it) == StayReason.OTHER_GROUP } shouldBe true

        val prompt = prompt(first, targets)!!
        prompt.name shouldBe "Alpha"
        prompt.unmatched shouldBe old.drop(20)
        prompt.candidates.single().let {
            it.key shouldBe "alphaxyz"
            it.name shouldBe "AlphaXYZ"
            it.covered shouldBe 20
        }

        // Picking AlphaXYZ adds a fallback: 1-20 still go to Alpha
        val answers = GroupAnswers().fallback(prompt.key, "alphaxyz")
        val second = match(old, targets, answers)
        old.all { second.targetOf(it) == it.id + 100 } shouldBe true
        prompt(second, targets, answers) shouldBe null
    }

    @Test
    fun `old downloads split across Alpha and AlphaXYZ, new entry only Alpha, asks about AlphaXYZ`() {
        val old = run(1, 20, 0, "Alpha") + run(21, 40, 0, "AlphaXYZ")
        val targets = run(1, 40, 100, "Alpha")
        val first = match(old, targets)
        old.take(20).all { first.targetOf(it) == it.id + 100 } shouldBe true
        val prompt = prompt(first, targets)!!
        prompt.key shouldBe "alphaxyz"
        prompt.unmatched shouldBe old.drop(20)
        prompt.candidates.single().key shouldBe "alpha"
        // Named alike the old group
        prompt.candidates.single().alike shouldBe true

        val answers = GroupAnswers().fallback("alphaxyz", "alpha")
        val second = match(old, targets, answers)
        old.all { second.targetOf(it) == it.id + 100 } shouldBe true
    }

    @Test
    fun `a fallback covering only some chapters asks again for the rest, without the groups tried`() {
        val old = run(1, 40, 0, "Alpha")
        val targets = run(1, 20, 100, "Alpha") + run(21, 37, 100, "AlphaXYZ") +
            run(38, 40, 100, "Beta Scans") + run(21, 23, 200, "Beta Scans")
        val first = prompt(match(old, targets), targets)!!
        first.candidates.map { it.key to it.covered } shouldBe listOf("alphaxyz" to 17, "beta scans" to 6)

        val answers = GroupAnswers().fallback("alpha", "alphaxyz")
        val second = match(old, targets, answers)
        old.take(37).all { second.targetOf(it) != null } shouldBe true
        val again = prompt(second, targets, answers)!!
        again.unmatched shouldBe old.drop(37)
        again.candidates.map { it.key to it.covered } shouldBe listOf("beta scans" to 3)

        val done = answers.fallback("alpha", "beta scans")
        val third = match(old, targets, done)
        old.all { third.targetOf(it) != null } shouldBe true
        prompt(third, targets, done) shouldBe null
    }

    @Test
    fun `Leave them leaves the chapters at stake and asks no more`() {
        val old = run(1, 4, 0, "Alpha")
        val targets = run(1, 2, 100, "Alpha") + run(3, 4, 100, "Beta")
        val answers = GroupAnswers().leave("alpha")
        val match = match(old, targets, answers)
        match.moves.size shouldBe 2
        match.staying(StayReason.OTHER_GROUP) shouldBe old.drop(2)
        prompt(match, targets, answers) shouldBe null
    }

    @Test
    fun `joint credits match either group without a question`() {
        val old = listOf(chapter(1, 1.0, "Alpha", "Beta"), chapter(2, 2.0, "Beta"))
        val targets = listOf(chapter(11, 1.0, "Beta"), chapter(12, 2.0, "Alpha", "Beta"))
        val match = match(old, targets)
        match.targetOf(old[0]) shouldBe 11
        match.targetOf(old[1]) shouldBe 12
        prompt(match, targets) shouldBe null
        DownloadMatcher.oldKey(old[0]) shouldBe "alpha & beta"
    }

    @Test
    fun `a joint upload counts for each of its groups as a candidate`() {
        val old = listOf(chapter(1, 1.0, "Gamma"))
        val targets = listOf(chapter(11, 1.0, "Alpha", "Beta"))
        val prompt = prompt(match(old, targets), targets)!!
        prompt.candidates.map { it.key }.toSet() shouldBe setOf("alpha", "beta")
    }

    @Test
    fun `several uploads in one group go to the one the chapter list shows first`() {
        val old = listOf(chapter(1, 5.0, "Alpha"))
        val targets = listOf(
            chapter(11, 5.0, "Alpha", order = 3),
            chapter(12, 5.0, "Alpha", order = 1),
            chapter(13, 5.0, "Beta", order = 0),
        )
        match(old, targets).targetOf(old[0]) shouldBe 12
        // A group order puts a joint upload with a preferred group first
        val joint = targets + chapter(14, 5.0, "Alpha", "Gamma", order = 9)
        match(old, joint, preferred = listOf("gamma")).targetOf(old[0]) shouldBe 14
    }

    @Test
    fun `two downloads of one chapter take two uploads, a third stays`() {
        val old = listOf(chapter(1, 5.0, "Alpha"), chapter(2, 5.0, "Alpha"), chapter(3, 5.0, "Alpha"))
        val targets = listOf(chapter(11, 5.0, "Alpha"), chapter(12, 5.0, "Alpha"))
        val match = match(old, targets)
        match.moves.map { it.target.id }.toSet() shouldBe setOf(11L, 12L)
        match.reasonOf(old[2]) shouldBe StayReason.DOWNLOADED
    }

    @Test
    fun `a chapter the new entry already has downloaded stays, its copy is never replaced`() {
        val old = listOf(chapter(1, 1.0, "Alpha"), chapter(2, 2.0, "Alpha"))
        val targets = listOf(chapter(11, 1.0, "Alpha"), chapter(12, 2.0, "Alpha"), chapter(13, 2.0, "Alpha"))
        val match = match(old, targets, downloaded = setOf(11, 12))
        match.reasonOf(old[0]) shouldBe StayReason.DOWNLOADED
        // Another upload of the same chapter is free, but the chapter is downloaded there already
        match.reasonOf(old[1]) shouldBe StayReason.DOWNLOADED
        match.moves shouldBe emptyList()
    }

    @Test
    fun `a download's own group isn't taken by another's fallback`() {
        val old = listOf(chapter(1, 1.0, "Alpha"), chapter(2, 1.0, "Beta"))
        val targets = listOf(chapter(11, 1.0, "Beta"))
        val answers = GroupAnswers().fallback("alpha", "beta")
        val match = match(old, targets, answers)
        match.targetOf(old[1]) shouldBe 11
        match.reasonOf(old[0]) shouldBe StayReason.DOWNLOADED
    }

    @Test
    fun `no group on the old side takes the only upload of its chapter`() {
        val old = listOf(chapter(1, 1.0), chapter(2, 2.0))
        val targets = listOf(chapter(11, 1.0, "Beta"), chapter(12, 2.0, "Beta"), chapter(13, 2.0, "Gamma"))
        val match = match(old, targets)
        match.targetOf(old[0]) shouldBe 11
        match.reasonOf(old[1]) shouldBe StayReason.OTHER_GROUP
        val prompt = prompt(match, targets)!!
        prompt.name shouldBe null
    }

    @Test
    fun `no group on both sides is the same group`() {
        val old = listOf(chapter(1, 1.0))
        val targets = listOf(chapter(11, 1.0, " "), chapter(12, 1.0, "Beta"))
        match(old, targets).targetOf(old[0]) shouldBe 11
    }

    @Test
    fun `a candidate named like the old source comes first`() {
        val old = run(1, 3, 0)
        val targets = run(1, 3, 100, "Scans Galore") + run(1, 2, 200, "Old Source Official") +
            run(1, 3, 300, "Other")
        val prompt = prompt(match(old, targets), targets)!!
        prompt.candidates.first().key shouldBe "old source official"
    }

    @Test
    fun `chapters the new entry doesn't have trigger no group question`() {
        val old = run(1, 5, 0, "Alpha")
        val targets = run(1, 3, 100, "Alpha")
        val match = match(old, targets)
        match.staying(StayReason.NO_CHAPTER) shouldBe old.drop(3)
        prompt(match, targets) shouldBe null
        // Nor a chapter question: nothing on the new entry could be them
        questions(match, targets) shouldBe emptyList()
    }

    @Test
    fun `an unnumbered download with the same name moves, one without asks which chapter`() {
        val old = listOf(
            chapter(1, null, "Alpha", name = "Notice"),
            chapter(2, null, "Alpha", name = "Side Story 2: Beach"),
        )
        val targets = listOf(
            chapter(11, 1.0, "Alpha", name = "Chapter 1", order = 0),
            chapter(12, null, "AlphaXYZ", name = "Extra 2", order = 1),
            chapter(13, null, "Alpha", name = "Side Story 2 - Beach Episode", order = 2),
            chapter(14, null, "Alpha", name = "notice", order = 3),
        )
        val match = match(old, targets)
        match.targetOf(old[0]) shouldBe 14
        match.reasonOf(old[1]) shouldBe StayReason.NO_CHAPTER
        val question = questions(match, targets)
            .single()
        question.old shouldBe old[1]
        // Own group first, then the closest name; the numbered chapter isn't likely
        question.likely.map { it.id } shouldBe listOf(13L, 12L)
        question.others.map { it.id } shouldBe listOf(11L)
    }

    @Test
    fun `shifted numbering asks by close name, never offers downloaded or taken chapters`() {
        val old = listOf(
            chapter(1, 41.0, "Alpha", name = "Chapter 41: Epilogue"),
            chapter(2, 1.0, "Alpha", name = "Chapter 1"),
        )
        val targets = listOf(
            chapter(11, 1.0, "Alpha", name = "Chapter 1"),
            chapter(12, 40.0, "Alpha", name = "Chapter 40"),
            chapter(13, 40.5, "Alpha", name = "Epilogue"),
            chapter(14, 40.6, "Alpha", name = "Epilogue (Extended)"),
        )
        val match = match(old, targets)
        match.targetOf(old[1]) shouldBe 11
        val question = questions(match, targets, downloaded = setOf(14L))
            .single()
        question.likely.map { it.id } shouldBe listOf(13L)
        // Chapter 1 is taken by the other download, 14 is downloaded
        question.others.map { it.id } shouldBe listOf(12L)
    }

    @Test
    fun `a prologue is chapter 0`() {
        val old = listOf(chapter(1, null, "Alpha", name = "Prologue"))
        val targets =
            listOf(chapter(11, 0.0, "Alpha", name = "Chapter 0"), chapter(12, 1.0, "Alpha", name = "Chapter 1"))
        val match = match(old, targets)
        val question = questions(match, targets)
            .single()
        question.likely.map { it.id } shouldBe listOf(11L)
    }

    @Test
    fun `fallbacks rank which chapter candidates after the own group`() {
        val old = listOf(chapter(1, null, "Alpha", name = "Extra"))
        val targets = listOf(
            chapter(11, null, "Gamma", name = "Extra", order = 0),
            chapter(12, null, "AlphaXYZ", name = "Bonus", order = 1),
        )
        val answers = GroupAnswers().fallback("alpha", "alphaxyz")
        // Gamma has the same name but isn't Alpha's group or fallback: asked about, not moved
        val match = match(old, targets, answers)
        prompt(match, targets, answers.leave("alpha")) shouldBe null
        val question = questions(match, targets, answers = answers)
        // Same name exists: no chapter question, it's a group question
        question shouldBe emptyList()
        match.reasonOf(old[0]) shouldBe StayReason.OTHER_GROUP

        val unnamed = listOf(chapter(2, null, "Alpha", name = "Side story"))
        val byGroup = match(unnamed, targets, answers)
        questions(byGroup, targets, answers = answers)
            .single().likely.map { it.id } shouldBe listOf(12L, 11L)
    }

    private fun DownloadMatch.suggestedOf(old: Chapter): List<Long> =
        (outcomes[old.id] as? MatchOutcome.Stay)?.suggested.orEmpty().map { it.id }

    @Test
    fun `the same name wins among one group's uploads of a number`() {
        val old = listOf(chapter(1, 5.0, "Alpha", name = "Chapter 5 (Redraw)"))
        val targets = listOf(
            chapter(11, 5.0, "Alpha", name = "Chapter 5", order = 0),
            chapter(12, 5.0, "Alpha", name = "chapter 5  (redraw)", order = 1),
        )
        match(old, targets).targetOf(old[0]) shouldBe 12
    }

    @Test
    fun `a volume restart goes to the same volume, never to another one`() {
        // Volumes as the source gives them
        val old = listOf(chapter(1, 1.0, "Alpha", name = "Vol.1 Ch.1", volume = "1"))
        val targets = listOf(
            chapter(11, 1.0, "Alpha", name = "Vol.2 Ch.1", volume = "2", order = 0),
            chapter(12, 1.0, "Alpha", name = "Vol.1 Ch.1", volume = "01", order = 1),
        )
        match(old, targets).targetOf(old[0]) shouldBe 12

        // Volumes only in the names, spelled differently on each side
        val named = listOf(chapter(2, 1.0, "Alpha", name = "Volume 1 Chapter 1"))
        val namedTargets = listOf(
            chapter(21, 1.0, "Alpha", name = "Vol. 2 Ch. 1", order = 0),
            chapter(22, 1.0, "Alpha", name = "Vol. 1 Ch. 1", order = 1),
        )
        match(named, namedTargets).targetOf(named[0]) shouldBe 22

        // Only the other volume's chapter 1: asked, with it offered
        val restartOnly = targets.take(1)
        val unsure = match(old, restartOnly)
        unsure.reasonOf(old[0]) shouldBe StayReason.UNSURE
        questions(unsure, restartOnly).single().likely.map { it.id } shouldBe listOf(11L)
    }

    @Test
    fun `a side story with an app-filled number isn't moved onto the chapter of that number`() {
        val old = listOf(chapter(1, 2.0, "Alpha", name = "Side Story 2: Beach"))
        val targets = listOf(
            chapter(11, 2.0, "Alpha", name = "Chapter 2", order = 0),
            chapter(12, 2.5, "Alpha", name = "Side Story 2 - Beach Episode", order = 1),
        )
        val match = match(old, targets)
        match.reasonOf(old[0]) shouldBe StayReason.UNSURE
        // The close name first, then the upload of its number
        questions(match, targets).single().likely.map { it.id } shouldBe listOf(12L, 11L)
    }

    @Test
    fun `numbers the app filled in that shifted are asked about`() {
        // Old "Festival" got 40.5; on the new entry 40.5 is "Beach" and "Festival" is 40.6
        val old = listOf(chapter(1, 40.5, "Alpha", name = "Festival"))
        val targets = listOf(
            chapter(11, 40.0, "Alpha", name = "Chapter 40", order = 0),
            chapter(12, 40.5, "Alpha", name = "Beach", order = 1),
            chapter(13, 40.6, "Alpha", name = "Festival", order = 2),
        )
        val match = match(old, targets)
        match.reasonOf(old[0]) shouldBe StayReason.UNSURE
        match.suggestedOf(old[0]) shouldBe listOf(12L)
        val question = questions(match, targets).single()
        question.likely.map { it.id } shouldBe listOf(13L, 12L)
        question.others.map { it.id } shouldBe listOf(11L)
    }

    @Test
    fun `a filled gap and a real chapter of one number are told apart both ways`() {
        val notice = listOf(chapter(1, 3.0, "Alpha", name = "Hiatus notice"))
        val real = listOf(chapter(11, 3.0, "Alpha", name = "Chapter 3"))
        match(notice, real).reasonOf(notice[0]) shouldBe StayReason.UNSURE

        val chapter = listOf(chapter(2, 3.0, "Alpha", name = "Chapter 3"))
        val filled = listOf(chapter(12, 3.0, "Alpha", name = "Hiatus notice"))
        match(chapter, filled).reasonOf(chapter[0]) shouldBe StayReason.UNSURE
    }

    @Test
    fun `a lettered number isn't a decimal one`() {
        val old = listOf(chapter(1, 19.1, "Alpha", name = "Chapter 19a", numberText = "19a"))
        val targets = listOf(chapter(11, 19.1, "Alpha", name = "Chapter 19.1"))
        match(old, targets).reasonOf(old[0]) shouldBe StayReason.UNSURE
    }

    @Test
    fun `different names of one chapter move when the old name shows the number`() {
        val old = listOf(
            chapter(1, 5.0, "Alpha", name = "Chapter 5: The Big Fight"),
            chapter(2, 12.0, "Alpha", name = "Ch. 12 - A Special Day"),
            chapter(3, 13.0, "Alpha", name = "Episode 13"),
        )
        val targets = listOf(
            chapter(11, 5.0, "Alpha", name = "Ch. 5"),
            chapter(12, 12.0, "Alpha", name = "Chapter 12"),
            chapter(13, 13.0, "Alpha", name = "The Return"),
        )
        val match = match(old, targets)
        match.moves.map { it.old.id to it.target.id } shouldBe listOf(1L to 11L, 2L to 12L, 3L to 13L)
    }

    @Test
    fun `another language is another chapter`() {
        val old = listOf(chapter(1, 1.0, "Alpha", language = "es"), chapter(2, 2.0, "Alpha", language = "es"))
        val targets = listOf(
            chapter(11, 1.0, "Alpha", language = "en", order = 0),
            chapter(12, 1.0, "Alpha", language = "es", order = 1),
            chapter(13, 2.0, "Alpha", language = "en"),
        )
        val match = match(old, targets)
        match.targetOf(old[0]) shouldBe 12
        // Only another language's upload: no chapter, nothing to ask
        match.reasonOf(old[1]) shouldBe StayReason.NO_CHAPTER
        questions(match, targets) shouldBe emptyList()
    }

    @Test
    fun `several languages for one chapter are asked about unless a language is known`() {
        val old = listOf(chapter(1, 1.0, "Alpha"))
        val targets = listOf(chapter(11, 1.0, "[en] Alpha"), chapter(12, 1.0, "[es] Alpha"))
        val unsure = match(old, targets)
        unsure.reasonOf(old[0]) shouldBe StayReason.UNSURE
        questions(unsure, targets).single().likely.map { it.id }.toSet() shouldBe setOf(11L, 12L)
        // The row's language, its old source's, settles it
        match(listOf(old[0].copy(language = "es")), targets).targetOf(old[0]) shouldBe 12
        // Language fields count like tags
        val fields = listOf(chapter(21, 1.0, "Alpha", language = "en"), chapter(22, 1.0, "Alpha", language = "fr"))
        match(old, fields).reasonOf(old[0]) shouldBe StayReason.UNSURE
        // Several languages for an aggregator source name no language
        match(listOf(old[0].copy(language = "mul")), fields).reasonOf(old[0]) shouldBe StayReason.UNSURE
        // A group's tag says more than a language filled in from the series
        val filled = listOf(chapter(2, 1.0, "Alpha", language = "en"))
        val tagged = listOf(
            chapter(31, 1.0, "[es] Alpha", language = "en", order = 0),
            chapter(32, 1.0, "[en] Alpha", language = "en", order = 1),
        )
        match(filled, tagged).targetOf(filled[0]) shouldBe 32
    }

    @Test
    fun `a download without a group takes the only upload in its language`() {
        val old = listOf(chapter(1, 1.0))
        val targets = listOf(
            chapter(11, 1.0, "Beta", language = "es"),
            chapter(12, 1.0, "Gamma", language = "en"),
        )
        match(listOf(old[0].copy(language = "en")), targets).targetOf(old[0]) shouldBe 12
        match(old, targets).reasonOf(old[0]) shouldBe StayReason.OTHER_GROUP
    }

    @Test
    fun `an unnumbered name moves only when one upload and one download have it`() {
        val extra = listOf(chapter(1, null, "Alpha", name = "Extra"))
        val one = listOf(chapter(11, null, "Alpha", name = "Extra"), chapter(12, null, "Beta", name = "Extra"))
        match(extra, one).targetOf(extra[0]) shouldBe 11

        val two = one + chapter(13, null, "Alpha", name = "extra")
        val unsure = match(extra, two)
        unsure.reasonOf(extra[0]) shouldBe StayReason.UNSURE
        unsure.suggestedOf(extra[0]) shouldBe listOf(11L, 13L)

        val twoOld = extra + chapter(2, null, "Alpha", name = "Extra")
        val both = match(twoOld, one)
        both.reasonOf(twoOld[0]) shouldBe StayReason.UNSURE
        both.reasonOf(twoOld[1]) shouldBe StayReason.UNSURE
    }

    @Test
    fun `More leaves out chapters of a number a download goes to`() {
        val old = listOf(chapter(1, 1.0, "Alpha"), chapter(2, null, "Alpha", name = "Omake"))
        val targets = listOf(
            chapter(11, 1.0, "Alpha", order = 0),
            chapter(12, 1.0, "Beta", order = 1),
            chapter(13, 2.0, "Alpha", order = 2),
            chapter(14, null, "Alpha", name = "Bonus", order = 3),
        )
        val question = questions(match(old, targets), targets).single()
        question.likely.map { it.id } shouldBe listOf(14L)
        question.others.map { it.id } shouldBe listOf(13L)
    }

    @Test
    fun `Which group preselects only a group that has every chapter, and only one`() {
        val old = run(1, 3, 0, "Alpha")
        val one = run(1, 3, 100, "Beta") + run(1, 2, 200, "Gamma")
        prompt(match(old, one), one)!!.coversAll shouldBe "beta"
        val two = run(1, 3, 100, "Beta") + run(1, 3, 200, "Gamma")
        prompt(match(old, two), two)!!.coversAll shouldBe null
        val none = run(1, 2, 100, "Beta") + run(3, 3, 200, "Gamma")
        prompt(match(old, none), none)!!.coversAll shouldBe null
    }

    @Test
    fun `volumes read from the volume or the name`() {
        ChapterIdentity.volumeOf(chapter(1, 1.0, volume = "02")) shouldBe "2"
        ChapterIdentity.volumeOf(chapter(1, 1.0, name = "Vol. 3 Ch. 1")) shouldBe "3"
        ChapterIdentity.volumeOf(chapter(1, 1.0, name = "Chapter 1")) shouldBe null
        DownloadMatcher.isExtra("Side Story 2: Beach") shouldBe true
        DownloadMatcher.isExtra("Chapter 12: A Special Day") shouldBe false
    }

    @Test
    fun `a language tag on one side only is the same group, two tags are another chapter`() {
        val old = listOf(chapter(1, 1.0, "Alpha"), chapter(2, 2.0, "[en] Alpha"))
        val targets = listOf(chapter(11, 1.0, "[en] Alpha"), chapter(12, 2.0, "[es] Alpha"))
        val match = match(old, targets)
        match.targetOf(old[0]) shouldBe 11
        match.reasonOf(old[1]) shouldBe StayReason.NO_CHAPTER
    }

    @Test
    fun `missing numbers never match a neighbour`() {
        val old = listOf(chapter(1, 3.0, "Alpha"))
        val targets = listOf(chapter(11, 2.0, "Alpha"), chapter(12, 4.0, "Alpha"))
        match(old, targets).reasonOf(old[0]) shouldBe StayReason.NO_CHAPTER
    }

    @Test
    fun `closeness compares words without filler`() {
        val a = DownloadMatcher.words("Side Story 2: Beach")
        DownloadMatcher.closeness(a, DownloadMatcher.words("Side Story 2 - Beach Episode")) shouldBe 1.0
        DownloadMatcher.closeness(a, DownloadMatcher.words("Extra 2")) shouldBe 0.25
        DownloadMatcher.words("Chapter 007") shouldBe setOf("7")
    }

    @Test
    fun `Match to chapter offers the likeliest chapter first, then its number, then the closest names and numbers`() {
        val row = chapter(1, 5.0, "Alpha")
        val targets = listOf(
            chapter(10, 4.0, "Alpha"),
            chapter(11, 5.0, "Beta"),
            chapter(12, 5.0, "Alpha"),
            chapter(13, 6.0, "Alpha"),
            chapter(14, null, "Alpha", name = "Side story"),
            chapter(15, 9.0, "Alpha"),
            chapter(16, 2.0, "Alpha"),
        )
        // Its own group's chapter 5 first, the other group's 5 next, then the rest by name and the nearest number,
        // downloaded ones left out
        DownloadMatcher.ranked(input(listOf(row), targets, downloaded = setOf(13))).map { it.id } shouldBe
            listOf(12L, 11L, 10L, 16L, 15L, 14L)
        // An unsure row: the uploads the matcher suggested lead
        val omake = chapter(2, null, "Alpha", name = "Omake")
        val news = listOf(chapter(20, 1.0, "Alpha"), chapter(21, null, "Alpha", name = "Omake"))
        DownloadMatcher.ranked(input(listOf(omake), news)).first().id shouldBe 21L
    }
}
