package neiro.match

import neiro.uploads.ChapterUploads
import tachiyomi.domain.chapter.model.Chapter

/**
 * What the user chose in the sheet: for each old group (by [DownloadMatcher.oldKey]) the groups ticked, top row first
 * ([ticked]; the order they are tried in), and for each row (by id) the chapter picked in Which chapter? ([picks];
 * absent: Leave).
 */
data class SheetChoices(
    val ticked: Map<String, List<String>> = emptyMap(),
    val picks: Map<Long, Long> = emptyMap(),
) {
    /** Ticks or unticks [candidate]; a new tick goes last, [SeriesSheet.toggle] puts it in row order. */
    fun toggle(oldKey: String, candidate: String): SheetChoices {
        val now = ticked[oldKey].orEmpty()
        return copy(ticked = ticked + (oldKey to if (candidate in now) now - candidate else now + candidate))
    }

    /** [target] null: Leave. */
    fun pick(oldId: Long, target: Long?): SheetChoices =
        copy(picks = if (target == null) picks - oldId else picks + (oldId to target))
}

/** How a row shows on a group card's strip. */
sealed interface BlockState {
    /** Matches: [colour] 0 for its own group, n for the card's row n - 1. */
    data class Placed(val colour: Int) : BlockState

    /** Stays a row: its chapter is downloaded already. */
    data object OnNew : BlockState

    /** Stays a row: no place (yet). */
    data object Open : BlockState
}

/** One row of a group card. */
data class StripBlock(val chapter: Chapter, val state: BlockState) {
    /** The colour it's filled with, null when it isn't. */
    val colour: Int?
        get() = (state as? BlockState.Placed)?.colour
}

/**
 * A group the card offers: [ticked]; [fills]: the striped chapters it fills given the ticked rows above it; [enabled]:
 * ticking or unticking it changes what moves (a row filling nothing below the ones above it can't, unless ticked).
 */
data class GroupRow(
    val candidate: GroupCandidate,
    val colour: Int,
    val ticked: Boolean,
    val fills: Int,
    val enabled: Boolean,
)

/**
 * An old group's rows, oldest first, as a strip ([blocks]), and the groups that can fill its gaps ([rows], in
 * [SeriesSheet.rowOrder]; none when it has no gaps other groups uploaded).
 */
data class GroupCard(val key: String, val name: String?, val blocks: List<StripBlock>, val rows: List<GroupRow>) {
    val placed: Int
        get() = blocks.count { it.state is BlockState.Placed }

    val onNew: Int
        get() = blocks.count { it.state == BlockState.OnNew }
}

/**
 * A Which chapter? card: the [question], the chapters it offers ([shown] as cards, [all] under More) and the one
 * [selected], as Match takes it (null: Leave). A chapter picked for another row isn't offered, nor under More another
 * upload of its number, except the card's own pick.
 */
class ChapterCard(val question: ChapterQuestion, val shown: List<Chapter>, val all: List<Chapter>, val selected: Long?)

/** What the sheet shows for [SheetChoices]: the group cards, the Which chapter? cards and the [moves] Match sends. */
class SheetState(val cards: List<GroupCard>, val chapters: List<ChapterCard>, val moves: List<DownloadMove>)

/**
 * The Match sheet of [input]'s rows. Each state is [DownloadMatcher.decide] for the sheet's choices ([decide]), and its
 * moves are what Match sends: a group's ticked rows, top first, are its fallbacks; a chapter not picked is left. Pure.
 */
class SeriesSheet(val input: MatchInput) {

    /** The old groups with gaps other groups uploaded, as first met, in the order the matcher meets them. */
    val prompts: List<GroupPrompt>

    /** What matches when every group is left: those moves are the old groups' own. */
    private val baseline: Set<Pair<Long, Long>>

    init {
        val left = decide(SheetChoices())
        prompts = left.prompts
        baseline = left.moves.mapTo(HashSet()) { it.old.id to it.target.id }
    }

    /** The old groups of the rows, in list order: one card each. */
    private val groups: List<String> by lazy { input.old.map(DownloadMatcher::oldKey).distinct() }

    /**
     * The [prompts] whose cards offer groups: those where some group would fill a chapter, given the opening choices of
     * the other cards. Where none would (each of their uploads is downloaded, or another card's group takes them),
     * there is nothing to choose.
     */
    val cardPrompts: List<GroupPrompt> by lazy {
        prompts.filter { prompt ->
            val others = opening.copy(ticked = opening.ticked - prompt.key)
            prompt.candidates.any { alone(prompt, it, others).isNotEmpty() }
        }
    }

    /** What Match does with [choices]. */
    internal fun decide(choices: SheetChoices): MatchDecision = DownloadMatcher.decide(input, choices)

    /**
     * Match all: every group fill taken, never a chapter. From the [opening] choices, each card with gaps and no group
     * of its own ticked takes its first group (most chapters filled, named alike first), until none is left. Which
     * chapter? cards are left as they are: those rows stay unmatched.
     */
    val acceptAll: SheetChoices by lazy {
        var choices = opening
        while (true) {
            val decided = decide(choices)
            val open = decided.prompts.firstOrNull { prompt ->
                val offered = prompt.candidates.mapTo(HashSet()) { it.key }
                choices.ticked[prompt.key].orEmpty().none { it in offered }
            } ?: break
            choices = choices.toggle(open.key, open.candidates.first().key)
        }
        choices
    }

    /** What Match all sends ([acceptAll]). */
    val allMoves: List<DownloadMove> by lazy { state(acceptAll).moves }

    /** Whether Match all sends something other than [moves] (what Match N sends); when not, one button does. */
    fun allDiffers(moves: List<DownloadMove>): Boolean =
        allMoves.mapTo(HashSet()) { it.old.id to it.target.id } != moves.mapTo(HashSet()) { it.old.id to it.target.id }

    /**
     * The choices the sheet opens with: for each card, the only group that has every striped chapter, when it fills
     * some, else the groups named like the old group or source when together they fill every striped chapter, none
     * twice. Never a chapter.
     */
    val opening: SheetChoices by lazy {
        var choices = SheetChoices()
        prompts.forEach { prompt ->
            val all = prompt.candidates.firstOrNull { it.key == prompt.coversAll }
            if (all != null && alone(prompt, all).isNotEmpty()) {
                choices = choices.toggle(prompt.key, all.key)
                return@forEach
            }
            val alike = prompt.candidates.filter { it.alike }
            if (alike.isEmpty()) return@forEach
            val union = alike.flatMap { alone(prompt, it) }
            val unmatched = prompt.unmatched.mapTo(HashSet()) { it.id }
            if (union.isNotEmpty() && union.size == union.toSet().size && union.toSet() == unmatched) {
                stripOrder.getValue(prompt.key).filter { it.alike }.forEach {
                    choices = choices.toggle(prompt.key, it.key)
                }
            }
        }
        choices
    }

    /** Each card's candidates left to right by the first striped chapter each fills on its own; ties in the matcher's. */
    private val stripOrder: Map<String, List<GroupCandidate>> by lazy {
        prompts.associate { prompt ->
            val position = stripOf(prompt.key).withIndex().associate { (index, chapter) -> chapter.id to index }
            val first = prompt.candidates.associate { candidate ->
                candidate.key to (alone(prompt, candidate).minOfOrNull { position.getValue(it) } ?: Int.MAX_VALUE)
            }
            prompt.key to prompt.candidates.sortedBy { first.getValue(it.key) }
        }
    }

    /**
     * Each card's rows, as shown: in [stripOrder], then the rows that fill nothing with the [opening] choices last. Fixed for the sheet, so rows stay put while they're ticked.
     */
    val rowOrder: Map<String, List<GroupCandidate>> by lazy {
        prompts.associate { prompt ->
            val rows = stripOrder.getValue(prompt.key)
            val counts = rowFills(prompt, rows, opening)
            prompt.key to rows.sortedBy { counts.getValue(it.key).isEmpty() }
        }
    }

    /** [choices] with [candidate] of old group [oldKey] ticked or unticked, the ticks in row order. */
    fun toggle(choices: SheetChoices, oldKey: String, candidate: String): SheetChoices {
        val toggled = choices.toggle(oldKey, candidate)
        return toggled.copy(ticked = toggled.ticked + (oldKey to inRowOrder(oldKey, toggled.ticked[oldKey].orEmpty())))
    }

    /** [keys] of old group [oldKey] in row order, the ones it doesn't offer dropped. */
    internal fun inRowOrder(oldKey: String, keys: Collection<String>): List<String> =
        rowOrder[oldKey].orEmpty().map { it.key }.filter { it in keys }

    fun state(choices: SheetChoices): SheetState {
        val decided = decide(choices)
        val shown = decided.moves.map { it.old.id to it.target.id }
        val offering = cardPrompts.associateBy { it.key }
        val cards = groups.map { key ->
            val prompt = offering[key]
                ?: return@map GroupCard(key, oldName(key), blocks(key, emptyList(), decided, emptySet()), emptyList())
            val rows = rowOrder.getValue(prompt.key)
            val ticked = choices.ticked[prompt.key].orEmpty()
            val fills = rowFills(prompt, rows, choices)
            GroupCard(
                key = prompt.key,
                name = prompt.name,
                blocks = blocks(prompt.key, rows, decided, ticked.toSet()),
                rows = rows.mapIndexed { index, candidate ->
                    val isTicked = candidate.key in ticked
                    val count = fills.getValue(candidate.key).size
                    val enabled = isTicked || count > 0 ||
                        decide(toggle(choices, prompt.key, candidate.key)).moves
                            .map { it.old.id to it.target.id } != shown
                    GroupRow(candidate, index + 1, isTicked, count, enabled)
                },
            )
        }
        return SheetState(cards, chapterCards(decided.questions, decided), decided.moves)
    }

    /** Old group [key]'s name as the source spells it; null for no group. */
    private fun oldName(key: String): String? =
        if (key ==
            DownloadMatcher.NO_GROUP
        ) {
            null
        } else {
            input.old.first { DownloadMatcher.oldKey(it) == key }.scanlators.joinToString(" & ")
        }

    /** The Which chapter? cards for [questions], each selected as [decided] takes its pick. */
    private fun chapterCards(questions: List<ChapterQuestion>, decided: MatchDecision): List<ChapterCard> {
        val asked = questions.mapTo(HashSet()) { it.old.id }
        val picked = decided.moves.filter { it.old.id in asked }.associate { it.old.id to it.target }
        return questions.map { question ->
            val selected = picked[question.old.id]
            val elsewhere = picked.filterKeys { it != question.old.id }.values
            val takenIds = elsewhere.mapTo(HashSet()) { it.id }
            val takenNumbers = elsewhere.filter { it.isRecognizedNumber }.mapTo(HashSet()) { it.chapterNumber }
            val likely = question.likely.filter { it.id !in takenIds }
            val all = likely + question.others.filter {
                it.id == selected?.id ||
                    (it.id !in takenIds && !(it.isRecognizedNumber && it.chapterNumber in takenNumbers))
            }
            val top = likely.take(DownloadMatcher.SHOWN_CANDIDATES)
            // A chapter picked through More stays in view, selected
            val shown = if (selected != null && top.none { it.id == selected.id }) top + selected else top
            ChapterCard(question, shown, all, selected?.id)
        }
    }

    /** For each of [rows], the chapters it fills given [choices]' ticked rows above it. */
    private fun rowFills(
        prompt: GroupPrompt,
        rows: List<GroupCandidate>,
        choices: SheetChoices,
    ): Map<String, List<Long>> {
        val ticked = choices.ticked[prompt.key].orEmpty()
        // Which chapter? picks come after the groups and never change what a group fills
        val groups = choices.copy(picks = emptyMap())
        return rows.withIndex().associate { (index, candidate) ->
            val above = rows.take(index).map { it.key }.filter { it in ticked }
            val trial = groups.copy(ticked = groups.ticked + (prompt.key to above + candidate.key))
            candidate.key to blocks(prompt.key, rows, decide(trial), above.toSet() + candidate.key)
                .filter { it.colour == index + 1 }
                .map { it.chapter.id }
        }
    }

    /** The chapters of [prompt]'s group that [candidate] fills when it's the group's only tick, the others' [base]. */
    private fun alone(prompt: GroupPrompt, candidate: GroupCandidate, base: SheetChoices = SheetChoices()): List<Long> {
        val only = base.copy(ticked = base.ticked + (prompt.key to listOf(candidate.key)))
        return blocks(prompt.key, listOf(candidate), decide(only), setOf(candidate.key))
            .filter { it.colour == 1 }
            .map { it.chapter.id }
    }

    /** Old group [key]'s rows, oldest first. */
    private fun stripOf(key: String): List<Chapter> =
        input.old.filter { DownloadMatcher.oldKey(it) == key }.sortedByDescending { it.sourceOrder }

    /**
     * Old group [key]'s strip for [decided]. A move that happens with every group left is the group's own (colour 0);
     * any other takes the colour of the first of [rows] (a [ticked] one first, for an upload credited to several) that
     * uploaded the chapter it moves onto, else the group's own.
     */
    private fun blocks(
        key: String,
        rows: List<GroupCandidate>,
        decided: MatchDecision,
        ticked: Set<String>,
    ): List<StripBlock> {
        val moved = decided.moves.associate { it.old.id to it.target }
        return stripOf(key).map { chapter ->
            val target = moved[chapter.id] ?: return@map StripBlock(
                chapter,
                if (chapter.id in decided.onNew) BlockState.OnNew else BlockState.Open,
            )
            if ((chapter.id to target.id) in baseline) return@map StripBlock(chapter, BlockState.Placed(0))
            val keys = ChapterUploads.groupsOf(target).map(ChapterUploads::normalized).filter { it.isNotEmpty() }
                .ifEmpty { listOf(DownloadMatcher.NO_GROUP) }
            val row = rows.indexOfFirst { it.key in keys && it.key in ticked }
                .takeIf { it >= 0 }
                ?: rows.indexOfFirst { it.key in keys }
            StripBlock(chapter, BlockState.Placed(row + 1))
        }
    }
}
