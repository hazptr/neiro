package neiro.match

import neiro.downloads.ChapterIdentity
import neiro.uploads.ChapterUploads
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.toChapterNumber
import kotlin.math.abs

/** One migrated row's download going onto [target], a chapter the series lists. */
data class DownloadMove(val old: Chapter, val target: Chapter)

/** Why a row stays a row. */
enum class StayReason {
    /** The series lists no chapter with its number (or, unnumbered, its name). */
    NO_CHAPTER,

    /** Only other groups uploaded its chapter, and no group picked for it has. */
    OTHER_GROUP,

    /** Its chapter is downloaded already, or another row goes there. */
    DOWNLOADED,

    /**
     * Its group has uploads of its number (or name) that may not be it: another name, volume or kind ("Side Story 2"
     * and "Chapter 2"), several languages, or a name several uploads share. Which chapter? decides.
     */
    UNSURE,
}

/** Where one row goes. */
sealed interface MatchOutcome {
    data class Move(val target: Chapter) : MatchOutcome

    /** [suggested]: for [StayReason.UNSURE], the uploads it may be. */
    data class Stay(val reason: StayReason, val suggested: List<Chapter> = emptyList()) : MatchOutcome
}

/**
 * The groups picked for gaps: for an old group (by [DownloadMatcher.oldKey]), the series' groups to try, in order, when
 * its own group has no upload of a chapter ([fallbacks]); the old groups left as they are ([left]).
 */
data class GroupAnswers(
    val fallbacks: Map<String, List<String>> = emptyMap(),
    val left: Set<String> = emptySet(),
) {
    fun fallback(oldKey: String, targetKey: String): GroupAnswers =
        copy(fallbacks = fallbacks + (oldKey to (fallbacks[oldKey].orEmpty() + targetKey)))

    fun leave(oldKey: String): GroupAnswers = copy(left = left + oldKey)
}

/**
 * What matching reads: the migrated rows with a download ([old], in list order), the chapters the series lists
 * ([targets], in list order) and which of them are downloaded ([targetDownloaded]), the series' group order
 * ([preferred]), the rows' source for rows without a group ([oldSourceName]), and the series' source's language for chapters
 * that name none ([targetLanguage]; a migrated row carries its old source's).
 */
class MatchInput(
    val old: List<Chapter>,
    val targets: List<Chapter>,
    val targetDownloaded: Set<Long> = emptySet(),
    val preferred: List<String> = emptyList(),
    val oldSourceName: String = "",
    val targetLanguage: String? = null,
) {
    /** The words of each of [targets]' names ([DownloadMatcher.words]), by id. */
    internal val targetWords: Map<Long, Set<String>> by lazy {
        targets.associate { it.id to DownloadMatcher.words(it.name) }
    }
}

/** Where each of [old] goes ([outcomes] by row id). */
class DownloadMatch(val old: List<Chapter>, val outcomes: Map<Long, MatchOutcome>) {
    val moves: List<DownloadMove>
        get() = old.mapNotNull { chapter ->
            (outcomes[chapter.id] as? MatchOutcome.Move)?.let { DownloadMove(chapter, it.target) }
        }

    fun staying(reason: StayReason): List<Chapter> =
        old.filter { (outcomes[it.id] as? MatchOutcome.Stay)?.reason == reason }
}

/** A series group that could fill a gap: uploads of [covered] of the unmatched chapters; [alike]: named alike. */
data class GroupCandidate(val key: String, val name: String?, val covered: Int, val alike: Boolean)

/** Old group [key] ([name], null for none): its rows that found only uploads of other groups ([unmatched]). */
data class GroupPrompt(
    val key: String,
    val name: String?,
    val unmatched: List<Chapter>,
    val candidates: List<GroupCandidate>,
) {
    /** The only candidate that has every unmatched chapter; null when none or several do. */
    val coversAll: String?
        get() = candidates.singleOrNull { it.covered == unmatched.size }?.key
}

/**
 * Which chapter? for [old], a row no listed chapter takes for sure: [likely] could be it, best first; [others] are the
 * rest of the series' free chapters, in list order.
 */
data class ChapterQuestion(val old: Chapter, val likely: List<Chapter>, val others: List<Chapter>)

/**
 * What [DownloadMatcher.decide] worked out: the [moves]; [onNew]: rows that stay because their chapter is downloaded;
 * [prompts]: the old groups with gaps other groups could fill, in order; [questions]: Which chapter? after the groups,
 * worked out when asked for (each compares a row with every free chapter).
 */
internal class MatchDecision(
    val moves: List<DownloadMove>,
    val onNew: Set<Long>,
    val prompts: List<GroupPrompt>,
    questions: Lazy<List<ChapterQuestion>>,
) {
    val questions: List<ChapterQuestion> by questions
}

/**
 * Matches migrated rows to the chapters their series lists, as the user would by hand: the same chapter (number, or
 * the name when the number isn't recognised; the same volume and language when both sides say) by the same group, and
 * where it can't tell, the sheet asks. Pure.
 */
object DownloadMatcher {

    /** The key for "no group". */
    const val NO_GROUP = ""

    /** At most this many likely chapters are offered before More. */
    const val SHOWN_CANDIDATES = 5

    /** How alike two names must be to count as the same chapter's ([closeness]). */
    private const val CLOSE = 0.5

    /** A row's group key: its groups, normalised and sorted, joined; [NO_GROUP] for none. */
    fun oldKey(chapter: Chapter): String =
        ChapterIdentity.groupKeys(chapter).sorted().joinToString(" & ").ifEmpty { NO_GROUP }

    /** [ChapterIdentity.groupKeys], with [NO_GROUP] for a chapter that credits none. */
    private fun groupKeys(
        chapter: Chapter,
    ): Set<String> = ChapterIdentity.groupKeys(chapter).ifEmpty { setOf(NO_GROUP) }

    /** The display name of old group [key] in [old], as the source spells it; null for no group. */
    internal fun oldName(key: String, old: List<Chapter>): String? =
        if (key == NO_GROUP) null else old.first { oldKey(it) == key }.scanlators.joinToString(" & ")

    /** [target] is an upload by one of [keys]. */
    private fun byGroups(keys: Set<String>, target: Chapter): Boolean {
        val targetKeys = groupKeys(target)
        return keys.any { key -> targetKeys.any { ChapterIdentity.sameGroupKey(key, it) } }
    }

    /** Not told apart by volume or language: equal where both sides name one. */
    private fun sameEdition(old: Chapter, target: Chapter, input: MatchInput): Boolean =
        sameLanguage(old, target, input) && sameVolume(old, target)

    private fun sameLanguage(old: Chapter, target: Chapter, input: MatchInput): Boolean =
        ChapterIdentity.sameLanguage(old, target, null, input.targetLanguage)

    /** The same volume where both name one (laxer than [ChapterIdentity.sameVolume]: the user confirms). */
    private fun sameVolume(old: Chapter, target: Chapter): Boolean {
        val oldVolume = ChapterIdentity.volumeOf(old) ?: return true
        val targetVolume = ChapterIdentity.volumeOf(target) ?: return true
        return oldVolume == targetVolume
    }

    /** Which of several uploads that fit comes first: the preferred group's, then the site's order. */
    private fun shownOrder(preferred: List<String>) = compareBy<Chapter> {
        ChapterUploads.preferenceRank(it.scanlators, preferred)
    }.thenBy { it.sourceOrder }

    /** [targets] by chapter number and by name, for [sameChapter]. */
    private class ChapterIndex(targets: List<Chapter>) {
        private val byNumber = targets.filter { it.isRecognizedNumber }.groupBy { it.chapterNumber }
        private val byName = targets.groupBy { normalizedName(it.name) }

        /** The uploads with [old]'s number, or with its name when it has none, of any volume or language. */
        fun sameChapter(old: Chapter): List<Chapter> = if (old.isRecognizedNumber) {
            byNumber[old.chapterNumber]
        } else {
            byName[normalizedName(old.name)]
        }.orEmpty()
    }

    /**
     * Whether [target], an upload of [old]'s number, looks like the same chapter when their names differ: the same
     * kind (a side story isn't a chapter) and number notation ("19a" isn't "19.1"), and a close name, or [old]'s name
     * shows the number ("Chapter 5: The Fight" and "Chapter 5"). A number the app filled in for a chapter whose name
     * has none ("Festival" as 40.5) doesn't count.
     */
    private fun looksLike(old: Chapter, target: Chapter, targetWords: Set<String>): Boolean {
        if (isExtra(old.name) != isExtra(target.name)) return false
        val oldNumber = old.number?.trim()?.lowercase()
        val targetNumber = target.number?.trim()?.lowercase()
        val lettered = listOf(oldNumber, targetNumber).any { it != null && it.lastOrNull()?.isLetter() == true }
        if (lettered && oldNumber != targetNumber) return false
        val oldWords = words(old.name)
        return closeness(oldWords, targetWords) >= CLOSE ||
            ChapterIdentity.formatNumber(target.chapterNumber) in oldWords
    }

    /**
     * Where each row of [input] goes. Tried in passes over every row, so a row's own group is never taken by another
     * one's fallback: its own group's uploads of its chapter; for a row without a group, the only upload of its
     * chapter; then each of its group's [answers] fallbacks in order. Of a group's uploads of the chapter, one of
     * another language or volume is another chapter; one with the same name wins, else one that looks like it
     * ([looksLike]), the preferred group's ([MatchInput.preferred]) or the site's first. It asks instead
     * ([StayReason.UNSURE]) when none looks like it, the uploads are in several languages and the row names none, or
     * (unnumbered, matched by name) more than one upload or row has the name. When one of the uploads it would take is
     * downloaded, or another row took them all, it stays; so does one no group of it or its fallbacks uploaded when
     * another group's upload of its chapter is downloaded. Each chapter takes at most one.
     */
    fun match(input: MatchInput, answers: GroupAnswers): DownloadMatch {
        val old = input.old
        val index = ChapterIndex(input.targets)
        val order = shownOrder(input.preferred)
        val outcomes = HashMap<Long, MatchOutcome>()
        val claimed = HashSet<Long>()
        val suggested = HashMap<Long, LinkedHashSet<Chapter>>()
        // Unnumbered rows of one group sharing a name can't be told apart by name
        val sharedNames = old.filter { !it.isRecognizedNumber }
            .groupingBy { oldKey(it) to normalizedName(it.name) }
            .eachCount()
            .filterValues { it > 1 }
            .keys

        fun suggest(chapter: Chapter, uploads: List<Chapter>) {
            suggested.getOrPut(chapter.id) { LinkedHashSet() } += uploads
        }

        fun settle(chapter: Chapter, uploads: List<Chapter>) {
            val sameLanguage = uploads.filter { sameLanguage(chapter, it, input) }
            if (sameLanguage.isEmpty()) return
            val (fits, otherVolume) = sameLanguage.partition { sameVolume(chapter, it) }
            if (fits.isEmpty()) return suggest(chapter, otherVolume)
            val languages = fits.mapNotNullTo(HashSet()) { ChapterIdentity.languageOf(it, input.targetLanguage) }
            if (ChapterIdentity.languageOf(chapter, null) == null && languages.size > 1) {
                return suggest(chapter, fits)
            }
            val name = normalizedName(chapter.name)
            val alike = when {
                chapter.isRecognizedNumber -> fits.filter { normalizedName(it.name) == name }
                    .ifEmpty { fits.filter { looksLike(chapter, it, input.targetWords.getValue(it.id)) } }
                fits.size == 1 && (oldKey(chapter) to name) !in sharedNames -> fits
                else -> emptyList()
            }
            if (alike.isEmpty()) return suggest(chapter, fits)
            val free = alike.filter { it.id !in claimed }
            outcomes[chapter.id] = if (alike.any { it.id in input.targetDownloaded } || free.isEmpty()) {
                MatchOutcome.Stay(StayReason.DOWNLOADED)
            } else {
                // A volume both sides name before one that names none
                val target = free.minWith(
                    compareBy<Chapter> { if (ChapterIdentity.volumeOf(it) != null) 0 else 1 }.then(order),
                )
                claimed += target.id
                MatchOutcome.Move(target)
            }
        }

        fun pass(uploads: (Chapter) -> List<Chapter>) {
            old.forEach { chapter ->
                if (chapter.id in outcomes) return@forEach
                uploads(chapter).takeIf { it.isNotEmpty() }?.let { settle(chapter, it) }
            }
        }

        pass { chapter -> index.sameChapter(chapter).filter { byGroups(groupKeys(chapter), it) } }
        pass { chapter ->
            if (oldKey(chapter) != NO_GROUP) return@pass emptyList()
            index.sameChapter(chapter).filter { sameLanguage(chapter, it, input) }.takeIf { it.size == 1 }.orEmpty()
        }
        val depth = answers.fallbacks.values.maxOfOrNull { it.size } ?: 0
        for (step in 0 until depth) {
            pass { chapter ->
                val fallback = answers.fallbacks[oldKey(chapter)]?.getOrNull(step) ?: return@pass emptyList()
                index.sameChapter(chapter).filter { byGroups(setOf(fallback), it) }
            }
        }
        old.forEach { chapter ->
            if (chapter.id in outcomes) return@forEach
            val unsure = suggested[chapter.id]
            outcomes[chapter.id] = when {
                unsure != null -> MatchOutcome.Stay(StayReason.UNSURE, unsure.toList())
                index.sameChapter(chapter).none { sameEdition(chapter, it, input) } ->
                    MatchOutcome.Stay(StayReason.NO_CHAPTER)
                // Another group's upload of it is downloaded: the series has the chapter, nothing to ask
                index.sameChapter(chapter).any { sameEdition(chapter, it, input) && it.id in input.targetDownloaded } ->
                    MatchOutcome.Stay(StayReason.DOWNLOADED)
                else -> MatchOutcome.Stay(StayReason.OTHER_GROUP)
            }
        }
        return DownloadMatch(old, outcomes)
    }

    /**
     * The next old group with gaps to offer groups for, null when there is none: the first old group (in [match]'s
     * order, not left in [answers]) with rows only other groups uploaded the chapter of ([StayReason.OTHER_GROUP]),
     * with those groups as candidates. Candidates named like [MatchInput.oldSourceName] or the old group come first (an
     * official source's chapters credit no group, an aggregator credits them to the publisher), then the most chapters
     * covered.
     */
    fun groupPrompt(input: MatchInput, match: DownloadMatch, answers: GroupAnswers): GroupPrompt? {
        val index = ChapterIndex(input.targets)
        val byKey = match.old.groupBy(::oldKey)
        for ((key, chapters) in byKey) {
            if (key in answers.left) continue
            val unmatched = chapters.filter {
                (match.outcomes[it.id] as? MatchOutcome.Stay)?.reason == StayReason.OTHER_GROUP
            }
            if (unmatched.isEmpty()) continue
            val tried = (if (key == NO_GROUP) setOf(NO_GROUP) else key.split(" & ").toSet()) +
                answers.fallbacks[key].orEmpty()
            // Candidate key to the chapters it covers and how the source spells it
            val covered = LinkedHashMap<String, MutableSet<Long>>()
            val names = HashMap<String, String?>()
            unmatched.forEach { chapter ->
                index.sameChapter(chapter).filter { sameEdition(chapter, it, input) }.forEach { upload ->
                    val groups = upload.scanlators.filter { it.isNotBlank() }
                    val keyed = groups.map { ChapterUploads.normalized(it) to it }.ifEmpty { listOf(NO_GROUP to null) }
                    keyed.forEach { (candidate, name) ->
                        if (tried.any { ChapterIdentity.sameGroupKey(it, candidate) }) return@forEach
                        covered.getOrPut(candidate) { HashSet() } += chapter.id
                        names.putIfAbsent(candidate, name)
                    }
                }
            }
            if (covered.isEmpty()) continue
            val alikeNames = listOf(lettersOnly(input.oldSourceName), lettersOnly(key))
                .filter { it.length >= MIN_ALIKE }
            val candidates = covered.map { (candidate, ids) ->
                val letters = lettersOnly(candidate)
                val alike = letters.length >= MIN_ALIKE && alikeNames.any { letters in it || it in letters }
                GroupCandidate(candidate, names[candidate], ids.size, alike)
            }.sortedWith(compareByDescending<GroupCandidate> { it.alike }.thenByDescending { it.covered })
            return GroupPrompt(
                key = key,
                name = oldName(key, match.old),
                unmatched = unmatched,
                candidates = candidates,
            )
        }
        return null
    }

    /**
     * Which chapter? for each row [match] isn't sure of ([StayReason.UNSURE]) or found no chapter for
     * ([StayReason.NO_CHAPTER]), when one of the series' free chapters (not downloaded, not taken by [match]) could be
     * it: one [match] suggested, one without a recognised number for a row without one, or one with a close name
     * ("Side Story 2: Beach" and "Side Story 2 - Beach Episode", old "Prologue" and new "Chapter 0"); never one of
     * another language. Likely ones are ranked its own group's first, then [answers]' fallbacks, then the closest name,
     * then the chapter list's order. The others leave out chapters of a number a row goes to.
     */
    fun chapterQuestions(input: MatchInput, match: DownloadMatch, answers: GroupAnswers): List<ChapterQuestion> {
        val moves = match.moves
        val taken = moves.mapTo(HashSet()) { it.target.id }
        val movedNumbers = moves.filter { it.target.isRecognizedNumber }.mapTo(HashSet()) { it.target.chapterNumber }
        val free = input.targets.filter { it.id !in input.targetDownloaded && it.id !in taken }
        val order = shownOrder(input.preferred)
        return match.old.mapNotNull { old ->
            val outcome = match.outcomes[old.id] as? MatchOutcome.Stay ?: return@mapNotNull null
            if (outcome.reason != StayReason.UNSURE && outcome.reason != StayReason.NO_CHAPTER) return@mapNotNull null
            val oldWords = words(old.name)
            val close = free.associate { it.id to closeness(oldWords, input.targetWords.getValue(it.id)) }
            val suggestedIds = outcome.suggested.mapTo(HashSet()) { it.id }
            val likely = free.filter { target ->
                val unnumbered = !old.isRecognizedNumber && !target.isRecognizedNumber
                val alike = unnumbered || close.getValue(target.id) >= CLOSE
                target.id in suggestedIds || (sameEdition(old, target, input) && alike)
            }
            if (likely.isEmpty()) return@mapNotNull null
            val tiers = listOf(groupKeys(old)) + answers.fallbacks[oldKey(old)].orEmpty().map { setOf(it) }
            fun tier(chapter: Chapter) = tiers.indexOfFirst { byGroups(it, chapter) }.takeIf { it >= 0 } ?: tiers.size
            val ranked = likely.sortedWith(
                compareBy<Chapter> { tier(it) }.thenByDescending { close.getValue(it.id) }.then(order),
            )
            val likelyIds = likely.mapTo(HashSet()) { it.id }
            val others = free.filter {
                it.id !in likelyIds && !(it.isRecognizedNumber && it.chapterNumber in movedNumbers)
            }
            ChapterQuestion(old, ranked, others.sortedBy { it.sourceOrder })
        }
    }

    /**
     * [input]'s rows matched with [choices]: each old group with gaps in turn takes the first of its ticked groups still
     * on offer, else is left, and matches again until none is left; then Which chapter? takes the picks. A pick onto a
     * chapter another row goes to, onto a downloaded one, or a second pick of one chapter is dropped.
     */
    internal fun decide(input: MatchInput, choices: SheetChoices): MatchDecision {
        var answers = GroupAnswers()
        var match = match(input, answers)
        val prompts = mutableListOf<GroupPrompt>()
        while (true) {
            val prompt = groupPrompt(input, match, answers) ?: break
            prompts += prompt
            val offered = prompt.candidates.mapTo(HashSet()) { it.key }
            val pick = choices.ticked[prompt.key].orEmpty().firstOrNull { it in offered }
            answers = if (pick != null) answers.fallback(prompt.key, pick) else answers.leave(prompt.key)
            match = match(input, answers)
        }
        val (matched, answered) = match to answers
        val questions = lazy { chapterQuestions(input, matched, answered) }
        val byId = input.targets.associateBy { it.id }
        val taken = matched.moves.mapTo(HashSet()) { it.target.id }
        val asked = if (choices.picks.isEmpty()) emptyList() else questions.value
        val picked = asked.mapNotNull { question ->
            val target = choices.picks[question.old.id]?.let(byId::get) ?: return@mapNotNull null
            DownloadMove(question.old, target).takeIf { target.id !in input.targetDownloaded && taken.add(target.id) }
        }
        return MatchDecision(
            moves = matched.moves + picked,
            onNew = matched.staying(StayReason.DOWNLOADED).mapTo(HashSet()) { it.id },
            prompts = prompts,
            questions = questions,
        )
    }

    /**
     * The chapters [input]'s one row ([MatchInput.old]) could go onto, likeliest first: the chapter [match] gives it,
     * then the uploads it suggested, then those of its number (or name), then the rest; within each, the closest name,
     * then the nearest number, then the chapter list's order. Downloaded chapters are left out.
     */
    fun ranked(input: MatchInput): List<Chapter> {
        val row = input.old.single()
        val outcome = match(input, GroupAnswers()).outcomes[row.id]
        val best = (outcome as? MatchOutcome.Move)?.target?.id
        val suggested = (outcome as? MatchOutcome.Stay)?.suggested.orEmpty().mapTo(HashSet()) { it.id }
        val same = ChapterIndex(input.targets).sameChapter(row).mapTo(HashSet()) { it.id }
        val rowWords = words(row.name)
        fun tier(chapter: Chapter) = when (chapter.id) {
            best -> 0
            in suggested -> 1
            in same -> 2
            else -> 3
        }
        return input.targets.filter { it.id !in input.targetDownloaded }.sortedWith(
            compareBy<Chapter> { tier(it) }
                .thenByDescending { closeness(rowWords, input.targetWords.getValue(it.id)) }
                .thenBy { numberDistance(row, it) }
                .then(shownOrder(input.preferred)),
        )
    }

    private fun numberDistance(a: Chapter, b: Chapter): Double =
        if (a.isRecognizedNumber && b.isRecognizedNumber) abs(a.chapterNumber - b.chapterNumber) else Double.MAX_VALUE

    /** Words that don't tell chapters apart. */
    private val fillerWords = setOf("chapter", "chap", "ch", "episode", "ep", "part", "the", "a", "of")

    /** Words before a chapter's number (or anywhere, without one) that make it something besides a chapter. */
    private val extraWords = setOf(
        "side", "extra", "extras", "special", "specials", "bonus", "omake", "notice", "hiatus", "announcement",
        "afterword", "gaiden", "interlude", "oneshot", "番外",
    )

    /** A number ("7", "40.5", "19a") or a run of letters. */
    private val token = Regex("\\p{N}+(?:\\.\\p{N}+)?(?:\\p{L}(?!\\p{L}))?|\\p{L}+")

    /** [name]'s words in order, lowercase, the volume left out, numbers written one way ("007" is "7"). */
    private fun tokens(name: String): List<String> = token
        .findAll(ChapterIdentity.volumeInName.replace(name.lowercase(), " "))
        .map { match ->
            val text = match.value
            if (!text.first().isDigit()) return@map text
            val number = text.toChapterNumber()
            if (number >= 0 &&
                text.last().isDigit()
            ) {
                ChapterIdentity.formatNumber(number)
            } else {
                text.trimStart('0').ifEmpty { "0" }
            }
        }
        .toList()

    /** [name]'s words, without filler; a prologue is chapter 0. */
    internal fun words(name: String): Set<String> = tokens(name)
        .filter { it !in fillerWords }
        .map { if (it == "prologue" || it == "prolog") "0" else it }
        .toSet()

    /** Whether [name] is a side story, notice or such: one of [extraWords] before its first number. */
    internal fun isExtra(name: String): Boolean =
        tokens(name).takeWhile { !it.first().isDigit() }.any { it in extraWords }

    /** The share of words two names have in common, of the longer one's: 1 for the same words, 0 for none. */
    internal fun closeness(a: Set<String>, b: Set<String>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        return a.count { it in b }.toDouble() / maxOf(a.size, b.size)
    }

    private fun lettersOnly(text: String): String = text.lowercase().filter { it.isLetterOrDigit() }

    /** Shortest name that counts as alike when one contains the other. */
    private const val MIN_ALIKE = 4

    private fun normalizedName(name: String): String = name.trim().lowercase().replace(whitespace, " ")

    private val whitespace = Regex("\\s+")
}
