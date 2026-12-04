package neiro.migration

import tachiyomi.domain.chapter.model.Chapter

/** What a migration does with the old entry's downloads that don't go onto the new entry. */
enum class NotMovedAction { KEEP, DELETE, TO_LOCAL }

/** A download going to Local source whose file name the Local folder already has: what Local ends up with. */
enum class LocalChoice { KEEP_LOCAL, KEEP_NEW, KEEP_BOTH }

/** Where a download sits on the review screen: the problem it has, or [FINE] (folded into one "Moving" row). */
enum class ReviewSection { OTHER_GROUP, UNSURE, NO_MATCH, DOWNLOADED, FINE }

/** The section [move] belongs in. Another group's upload is fine once any group is allowed. */
fun sectionOf(move: DownloadMove, options: MatchOptions): ReviewSection = when (move.status) {
    MoveStatus.MATCHED -> ReviewSection.FINE
    MoveStatus.AMBIGUOUS -> ReviewSection.UNSURE
    MoveStatus.OTHER_GROUP -> if (options.allowAnyGroup) ReviewSection.FINE else ReviewSection.OTHER_GROUP
    MoveStatus.TARGET_DOWNLOADED -> ReviewSection.DOWNLOADED
    MoveStatus.NO_MATCH -> ReviewSection.NO_MATCH
}

/** True when some download has a problem, so the user is asked before anything moves. */
fun needsReview(plan: List<DownloadMove>, options: MatchOptions): Boolean =
    plan.any { sectionOf(it, options) != ReviewSection.FINE }

/**
 * One old download on the review screen. [moving]: it goes onto [DownloadMove.target] (replacing the copy there when
 * that is downloaded); otherwise it is not moved. [section] stays where the plan put it, also after a pick by hand.
 */
data class ReviewRow(
    val move: DownloadMove,
    val section: ReviewSection,
    val moving: Boolean,
) {
    val old: Chapter get() = move.old
    val target: Chapter? get() = move.target

    /** Ends up on the new entry. */
    val onto: Boolean get() = moving && move.target != null

    /** Ends up on the new entry in place of the copy already there. */
    val replaces: Boolean get() = onto && move.targetDownloaded

    companion object {
        /**
         * Defaults never lose anything: problems start as not moved, except an unsure match, which goes onto the first
         * upload; a download the new entry already has stays there.
         */
        fun of(move: DownloadMove, options: MatchOptions): ReviewRow {
            val section = sectionOf(move, options)
            val moving = move.target != null &&
                !move.targetDownloaded &&
                (section == ReviewSection.FINE || section == ReviewSection.UNSURE)
            return ReviewRow(move, section, moving)
        }
    }
}

/**
 * The outcome of a review, as the file work needs it. [moves]: rows going onto the new entry (a downloaded target is
 * replaced). [notMovedChapters]: the listed downloads that don't move, the only ones [notMoved] acts on (not ones
 * whose files a move takes: duplicate uploads go with it). [local]: for
 * downloads going to Local whose file name is taken there, the old file name to what Local keeps; any other taken
 * name found when the files move stays with the old entry. [localVerify]: names of [local] on Keep Local only because
 * the copies were identical at the review: checked again before the incoming one is dropped.
 */
data class DownloadDecisions(
    val moves: List<DownloadMove>,
    val notMoved: NotMovedAction,
    val notMovedChapters: List<Chapter>,
    val local: Map<String, LocalChoice>,
    val localVerify: Set<String> = emptySet(),
) {
    val notMovedCount: Int get() = notMovedChapters.size
}

/**
 * The old entry's downloads a migration deletes: only the listed ones that don't move, and only when Delete was
 * chosen and the folder isn't shared with the new entry (its files there can carry the same names).
 */
fun chaptersToDelete(decisions: DownloadDecisions, shared: Boolean): List<Chapter> =
    if (decisions.notMoved == NotMovedAction.DELETE && !shared) decisions.notMovedChapters else emptyList()

/** The old entry's downloads To Local moves: the listed ones that don't move, when To Local was chosen. */
fun chaptersToLocal(decisions: DownloadDecisions): List<Chapter> =
    if (decisions.notMoved == NotMovedAction.TO_LOCAL) decisions.notMovedChapters else emptyList()

/**
 * The files each of [notMoved] (in order) may be deleted or moved to Local with: its own ([filesOf], compared by
 * [key]), never one that the old chapter of a planned move ([moving]) also names, since two downloads can share a file
 * name and a move can fail or be skipped when it runs; each file goes to the first chapter naming it.
 */
fun <T, K> notMovedFiles(
    notMoved: List<Chapter>,
    moving: List<Chapter>,
    filesOf: (Chapter) -> List<T>,
    key: (T) -> K,
): List<NotMovedFiles<T>> {
    val held = moving.flatMapTo(HashSet()) { chapter -> filesOf(chapter).map(key) }
    val claimed = HashMap<K, Chapter>()
    return notMoved.map { chapter ->
        val all = filesOf(chapter)
        val own = all.filter { file -> key(file).let { it !in held && claimed.putIfAbsent(it, chapter) == null } }
        val with = if (own.isEmpty()) all.firstNotNullOfOrNull { claimed[key(it)] } else null
        NotMovedFiles(chapter, own, with, held = own.isEmpty() && with == null && all.isNotEmpty())
    }
}

/**
 * A listed download that isn't moved and what it acts on: its own [files]; with none of its own, the earlier listed
 * download that took them ([with]: it shares that one's outcome), or [held]: a planned move names them all, so they
 * stay out of it (the download is kept).
 */
data class NotMovedFiles<T>(val chapter: Chapter, val files: List<T>, val with: Chapter?, val held: Boolean)

/**
 * How rows that don't move share files on a review: [heldBy]: row id to the moving row whose moved file is all its
 * files (duplicate uploads of one file; it goes along with that move); [kept]: rows whose files moving rows name but
 * don't move (a mover's other files): they stay with the old entry whatever the not-moved choice; [with]: row id to the
 * earlier listed row that takes its files (it goes as that one does).
 */
data class FileShares(
    val heldBy: Map<Long, ReviewRow> = emptyMap(),
    val kept: Set<Long> = emptySet(),
    val with: Map<Long, Long> = emptyMap(),
) {
    /** Rows the not-moved choice doesn't act on. */
    val untouched: Set<Long> get() = heldBy.keys + kept
}

/** See [ReviewState.localDrops]. */
data class LocalDrops(val identical: Int, val deleted: Int) {
    val total: Int get() = identical + deleted
}

/**
 * The clashes worth reading to tell whether both copies are identical ([names]: old chapter id to file name): the same
 * known size on both sides ([oldSizes] by name, [localSizes] by lowercase name), in order, as long as their total stays
 * within [limit] bytes.
 */
fun identicalCandidates(
    names: Map<Long, String>,
    oldSizes: Map<String, Long>,
    localSizes: Map<String, Long>,
    limit: Long,
): List<Long> {
    var total = 0L
    return names.mapNotNull { (id, name) ->
        val size = oldSizes[name] ?: return@mapNotNull null
        val local = localSizes[name.lowercase()] ?: return@mapNotNull null
        if (!sameSize(size, local) || total + size > limit) return@mapNotNull null
        total += size
        id
    }
}

/**
 * The not-moved choice a review starts from: the one carried in this bulk run ([inRun]), else the remembered one,
 * never Delete: a destructive choice is only ever made on the screen that shows it.
 */
fun startingNotMoved(inRun: NotMovedAction?, remembered: NotMovedAction): NotMovedAction =
    inRun ?: remembered.takeIf { it != NotMovedAction.DELETE } ?: NotMovedAction.KEEP

/**
 * The review as the user is editing it. [local]: the user's choices for Local name clashes by old chapter id (the
 * default is [LocalChoice.KEEP_BOTH], or [LocalChoice.KEEP_LOCAL] for [localDefault]: rows shown in the clash state
 * whose copies were identical, for as long as they don't move); [picks]: old chapter id to the target the user picked by hand, always a row that
 * moves; [chosen]: old chapter id to the move (true) or skip (false) the user set on that row (by row, section,
 * selection, picker). Only moving rows hold a target against [replan]: picks first, then rows moved by hand keep
 * theirs; a skip by hand stays a skip whatever the row's target becomes.
 */
data class ReviewState(
    val rows: List<ReviewRow>,
    val options: MatchOptions,
    val notMoved: NotMovedAction,
    val local: Map<Long, LocalChoice> = emptyMap(),
    val picks: Map<Long, Long> = emptyMap(),
    val chosen: Map<Long, Boolean> = emptyMap(),
    val localDefault: Set<Long> = emptySet(),
) {
    val ontoCount: Int get() = rows.count { it.onto }
    val notMovedCount: Int get() = rows.size - ontoCount

    fun localChoice(oldId: Long): LocalChoice =
        local[oldId] ?: if (oldId in localDefault) LocalChoice.KEEP_LOCAL else LocalChoice.KEEP_BOTH

    /** Row [oldId] is on Keep Local only because the copies were identical, not by the user's choice. */
    fun inLocalByDefault(oldId: Long): Boolean = oldId !in local && oldId in localDefault

    /**
     * Rows going to Local whose incoming copy Local's own replaces (also ones going as such a row does): [LocalDrops]
     * splits identical copies (nothing lost) from Keep Local chosen by hand (the incoming copy is deleted).
     */
    fun localDrops(review: DownloadReview, shares: FileShares = fileShares(review)): LocalDrops {
        val clashes = localRows(review, shares).mapTo(HashSet()) { it.old.id }
        var identical = 0
        var deleted = 0
        rows.forEach { row ->
            val settledBy = shares.with[row.old.id] ?: row.old.id
            if (row.onto || settledBy !in clashes || localChoice(settledBy) != LocalChoice.KEEP_LOCAL) return@forEach
            if (inLocalByDefault(settledBy)) identical++ else deleted++
        }
        return LocalDrops(identical, deleted)
    }

    /**
     * Local clashes whose copies are identical ([ids]) start at Keep Local, only for rows shown in the clash state now
     * and not set by hand; a row that was moving was never shown there and keeps Keep both.
     */
    fun withLocalDefaults(review: DownloadReview, ids: Set<Long>): ReviewState {
        val shown = localRows(review).mapTo(HashSet()) { it.old.id }
        return copy(localDefault = localDefault + ids.filter { it in shown && it !in local })
    }

    /**
     * A row that leaves the clash state loses the identical default for good: one that moves, one whose file a move
     * takes ([FileShares.heldBy]) and one that goes with another row's files ([FileShares.with]).
     */
    private fun dropDefaults(review: DownloadReview): ReviewState {
        if (localDefault.isEmpty()) return this
        val shares = fileShares(review)
        val gone = rows.filter { it.onto }.mapTo(HashSet()) { it.old.id } + shares.untouched + shares.with.keys
        return if (localDefault.none { it in gone }) this else copy(localDefault = localDefault - gone)
    }

    /**
     * How rows that don't move share files ([DownloadReview.fileNames]: the old folder before anything moves), as the
     * file work will find them ([notMovedFiles]). A move takes only its first file, so a row goes along with a move
     * only when its files are all moving rows' first files.
     */
    fun fileShares(review: DownloadReview): FileShares {
        if (review.copy || review.fileNames.isEmpty()) return FileShares()
        fun names(chapter: Chapter) = review.fileNames[chapter.id].orEmpty()
        val moving = rows.filter { it.onto }
        val firstMover = HashMap<String, ReviewRow>()
        moving.forEach { row -> names(row.old).firstOrNull()?.let { firstMover.putIfAbsent(it, row) } }
        val entries = notMovedFiles(rows.filter { !it.onto }.map { it.old }, moving.map { it.old }, ::names, { it })
        val (taken, kept) = entries.filter { it.held }.partition { entry ->
            names(entry.chapter).all { it in firstMover }
        }
        return FileShares(
            heldBy = taken.associate { entry -> entry.chapter.id to firstMover.getValue(names(entry.chapter).first()) },
            kept = kept.mapTo(HashSet()) { it.chapter.id },
            with = entries.mapNotNull { entry -> entry.with?.let { entry.chapter.id to it.id } }.toMap(),
        )
    }

    /** Rows that don't move whose files a move takes along ([FileShares.heldBy]). */
    fun held(review: DownloadReview): Set<Long> = fileShares(review).heldBy.keys

    /**
     * How many downloads the not-moved choice acts on: rows that don't move, less the ones a move takes along or holds
     * ([FileShares.untouched]).
     */
    fun notMovedShown(review: DownloadReview, shares: FileShares = fileShares(review)): Int =
        rows.count { !it.onto && it.old.id !in shares.untouched }

    /** The screen shows the not-moved choice: something it acts on, and the old entry's files can change. */
    fun choiceShown(review: DownloadReview): Boolean = !review.copy && notMovedShown(review) > 0

    /**
     * Rows going to Local whose file name is taken there ([DownloadReview.localClashes]), each file once: not ones a
     * move takes along ([FileShares.heldBy]), nor ones whose files an earlier listed row takes ([FileShares.with]),
     * which go as that row's choice says.
     */
    fun localRows(review: DownloadReview, shares: FileShares = fileShares(review)): List<ReviewRow> {
        if (review.copy || notMoved != NotMovedAction.TO_LOCAL) return emptyList()
        return rows.filter {
            val id = it.old.id
            !it.onto && id in review.localClashes && id !in shares.untouched && id !in shares.with
        }
    }

    /**
     * Rows [ids] go onto their targets ([moving]) or aren't moved. A target takes one download: a row that went to a
     * target one of [ids] now takes is not moved any more. Rows without a target can't move. A picked row that stops
     * moving lets go of its pick, so the row the pick held back gets its match again. A row whose file a move takes
     * along ([FileShares.heldBy]) never moves on its own: it would move that file twice.
     */
    fun setMoving(review: DownloadReview, ids: Set<Long>, moving: Boolean): ReviewState {
        if (moving) return setOnto(review, ids - held(review))
        val dropped = picks.keys.filterTo(HashSet()) { it in ids }
        val skipped = copy(
            rows = rows.map { if (it.old.id in ids) it.copy(moving = false) else it },
            picks = picks - dropped,
            chosen = chosen + rows.filter { it.old.id in ids }.associate { it.old.id to false },
        )
        return if (dropped.isEmpty()) skipped.dropDefaults(review) else skipped.replan(review, options)
    }

    private fun setOnto(review: DownloadReview, ids: Set<Long>): ReviewState {
        val applied = applyMoving(ids)
        val set = applied.rows.filter { it.old.id in ids && it.onto }.map { it.old.id }
        // A row that lost its target to one set here didn't choose that
        val displaced = rows.zip(applied.rows).filter { (before, after) -> before.moving && !after.moving }
            .map { it.first.old.id }.filter { it !in ids }
        return applied.copy(chosen = chosen - displaced.toSet() + set.associateWith { true }).dropDefaults(review)
    }

    private fun applyMoving(ids: Set<Long>): ReviewState {
        // Target id to the row going there; the rows set here win, in row order
        val claimed = HashMap<Long, Long>()
        val set = rows.map { row ->
            val target = row.target
            if (row.old.id in ids && target != null && claimed.putIfAbsent(target.id, row.old.id) == null) {
                row.copy(moving = true)
            } else {
                row
            }
        }
        return copy(
            rows = set.map { row ->
                val owner = row.target?.let { claimed[it.id] }
                if (row.moving && owner != null && owner != row.old.id) row.copy(moving = false) else row
            },
        )
    }

    /**
     * Every row listed in [section] moves or not (not ones a move takes along: they are listed with it). Outside
     * [ReviewSection.DOWNLOADED], a row picked onto a chapter that has a copy keeps its choice: replacing is chosen per
     * row.
     */
    fun setSection(review: DownloadReview, section: ReviewSection, moving: Boolean): ReviewState {
        val held = held(review)
        return setMoving(
            review,
            rows.filter {
                it.section == section &&
                    it.old.id !in held &&
                    (section == ReviewSection.DOWNLOADED || !moving || !it.move.targetDownloaded)
            }.mapTo(HashSet()) { it.old.id },
            moving,
        )
    }

    /** Rows [ids] (a group shown together) move or not; moving never replaces a copy there, that is chosen per row. */
    fun setRows(review: DownloadReview, ids: Set<Long>, moving: Boolean): ReviewState = setMoving(
        review,
        rows.filter { it.old.id in ids && (!moving || !it.move.targetDownloaded) }.mapTo(HashSet()) { it.old.id },
        moving,
    )

    /** Leaves every download where it is, with the old entry. */
    fun skipAll(review: DownloadReview): ReviewState = copy(
        rows = rows.map { it.copy(moving = false) },
        notMoved = NotMovedAction.KEEP,
        picks = emptyMap(),
        chosen = rows.associate { it.old.id to false },
        localDefault = emptySet(),
    )

    fun setLocal(ids: Collection<Long>, choice: LocalChoice): ReviewState =
        copy(local = local + ids.associateWith { choice })

    fun withNotMoved(action: NotMovedAction): ReviewState = copy(notMoved = action)

    /**
     * Row [oldId] goes onto [target] (null: isn't moved and lets go of any target it picked). The row stays in its
     * section; another row's pick of [target] is dropped, and every row not picked is matched again ([replan]), so a
     * row that went to [target] loses it and one a pick held back gets its match again.
     */
    fun pick(review: DownloadReview, oldId: Long, target: Chapter?): ReviewState {
        if (rows.none { it.old.id == oldId }) return this
        if (target == null) {
            return copy(picks = picks - oldId, chosen = chosen + (oldId to false)).replan(review, options)
        }
        val others = picks.filter { (id, picked) -> id != oldId && picked != target.id }
        return copy(picks = others + (oldId to target.id), chosen = chosen + (oldId to true)).replan(review, options)
    }

    /**
     * Rows of this state whose move [after] changed for any reason, not counting rows the user acted on ([acted]): one
     * that stops moving, starts moving, or moves onto another target. A row that doesn't move either way isn't named,
     * whatever happened to its match. They are named, as they are in [after], with an undo.
     */
    fun displaced(after: ReviewState, acted: Set<Long>): List<ReviewRow> {
        val now = after.rows.associateBy { it.old.id }
        return rows.mapNotNull { row ->
            val next = now[row.old.id] ?: return@mapNotNull null
            next.takeIf { row.old.id !in acted && row.movingTarget != next.movingTarget }
        }
    }

    private val ReviewRow.movingTarget: Long? get() = target?.id?.takeIf { onto }

    /**
     * Plans again with [newOptions], from scratch: picked rows first keep their target, section and move (a target two
     * picks name goes to the first), then rows moved by hand keep their target; the rest are matched among the targets
     * left, rows skipped by hand last, among what the others left (a skip never takes a match from a row that may
     * move), and they stay skipped.
     */
    fun replan(review: DownloadReview, newOptions: MatchOptions): ReviewState {
        val byId = review.targets.associateBy { it.id }
        val oldIds = review.oldChapters.mapTo(HashSet()) { it.id }
        val claimed = HashSet<Long>()
        val kept = LinkedHashMap<Long, Chapter>()
        picks.forEach { (oldId, targetId) ->
            val target = byId[targetId] ?: return@forEach
            if (oldId in oldIds && claimed.add(targetId)) kept[oldId] = target
        }
        val held = LinkedHashMap<Long, Chapter>()
        rows.forEach { row ->
            val id = row.old.id
            val target = row.target?.let { byId[it.id] } ?: return@forEach
            if (chosen[id] == true && row.onto && id in oldIds && id !in kept && claimed.add(target.id)) {
                held[id] = target
            }
        }
        val (skipped, rest) = review.oldChapters
            .filter { it.id !in kept && it.id !in held }
            .partition { chosen[it.id] == false }
        val first = DownloadMatcher.plan(
            rest,
            review.targets.filter { it.id !in claimed },
            review.targetDownloaded,
            newOptions,
        )
        first.forEach { move -> move.target?.let { claimed += it.id } }
        val second = DownloadMatcher.plan(
            skipped,
            review.targets.filter { it.id !in claimed },
            review.targetDownloaded,
            newOptions,
        )
        val planned = (first + second).associateBy { it.old.id }
        val before = rows.associateBy { it.old.id }
        val keptChoices = HashMap<Long, Boolean>()
        val newRows = review.oldChapters.map { old ->
            val previous = before[old.id]
            kept[old.id]?.let { target ->
                val move = DownloadMatcher.row(old, target, review.targetDownloaded, newOptions.groupMapping)
                keptChoices[old.id] = true
                return@map ReviewRow(move, previous?.section ?: sectionOf(move, newOptions), true)
            }
            held[old.id]?.let { target ->
                val move = DownloadMatcher.row(old, target, review.targetDownloaded, newOptions.groupMapping)
                    .copy(ambiguous = previous?.move?.ambiguous == true)
                keptChoices[old.id] = true
                return@map ReviewRow(move, sectionOf(move, newOptions), true)
            }
            val row = ReviewRow.of(planned.getValue(old.id), newOptions)
            if (chosen[old.id] != false) return@map row
            keptChoices[old.id] = false
            row.copy(moving = false)
        }
        return copy(rows = newRows, options = newOptions, picks = kept.mapValues { it.value.id }, chosen = keptChoices)
            .dropDefaults(review)
    }

    /**
     * What the file work does. Copying never touches the old entry's files, so nothing is "not moved" there; with
     * nothing not moved the screen never showed the not-moved choice, so it is Keep. A folder shared with the new
     * entry never offers Delete.
     */
    fun decide(review: DownloadReview): DownloadDecisions {
        val moves = rows.filter { it.onto }.map { it.move }
        if (review.copy) return DownloadDecisions(moves, NotMovedAction.KEEP, emptyList(), emptyMap())
        val shares = fileShares(review)
        val clashes = localRows(review, shares)
        val local = clashes.associate { review.localClashes.getValue(it.old.id) to localChoice(it.old.id) }
        val localVerify = clashes
            .filter { it.old.id !in this.local && it.old.id in localDefault }
            .mapTo(HashSet()) { review.localClashes.getValue(it.old.id) }
        val listed = rows.filter { !it.onto && it.old.id !in shares.heldBy }.map { it.old }
        return DownloadDecisions(
            moves = moves,
            notMoved = when {
                notMovedShown(review, shares) == 0 -> NotMovedAction.KEEP
                review.shared && notMoved == NotMovedAction.DELETE -> NotMovedAction.KEEP
                else -> notMoved
            },
            notMovedChapters = listed,
            local = local,
            localVerify = localVerify,
        )
    }

    companion object {
        fun of(plan: List<DownloadMove>, options: MatchOptions, notMoved: NotMovedAction): ReviewState =
            ReviewState(plan.map { ReviewRow.of(it, options) }, options, notMoved)

        /** Where [review] starts: the plan's defaults; never Delete in a folder shared with the new entry. */
        fun start(review: DownloadReview): ReviewState = of(
            review.plan,
            review.options,
            review.notMoved.takeUnless { review.shared && it == NotMovedAction.DELETE } ?: NotMovedAction.KEEP,
        )
    }
}
