package neiro.migrators

/**
 * The sources a migrator into [sourceId] is offered entries of: its own and [fromSourceIds], minus the sources of other
 * installed extensions ([otherIds]). Null when [sourceId] isn't one of the extension's sources ([ownIds]).
 */
internal fun offeredSources(
    sourceId: Long,
    fromSourceIds: Set<Long>,
    ownIds: Set<Long>,
    otherIds: Set<Long>,
): Set<Long>? {
    if (sourceId !in ownIds) return null
    return fromSourceIds.filterTo(HashSet()) { it in ownIds || it !in otherIds } + sourceId
}

/** A library entry as far as offering it goes. */
internal data class OfferCandidate(val mangaId: Long, val sourceId: Long)

/** The entries of [entries] a migrator with [version] is offered, in their order. */
internal fun <T> entriesToOffer(
    entries: List<T>,
    candidate: (T) -> OfferCandidate,
    sources: Set<Long>,
    versions: Map<Long, Int>,
    version: Int,
): List<T> = entries.filter {
    val c = candidate(it)
    c.sourceId in sources && (versions[c.mangaId] ?: 0) < version
}

/**
 * An offered entry and the url the migrator resolved it to in the target source, or null when it stays as it is.
 */
internal data class Resolved(val mangaId: Long, val sourceId: Long, val url: String, val targetUrl: String?)

/**
 * Entries that end up as one entry at [url] in the target source.
 *
 * @property keeperId the entry row that stays: an entry already at [url] in the target source, or the first resolved
 *   entry, which [moved] there.
 * @property members the other resolved entries, merged into the keeper and taken out of the library.
 * @property detailsFrom the resolved entry whose result describes the keeper: the keeper itself when it was offered,
 *   otherwise the first one.
 */
internal data class MergeGroup(
    val url: String,
    val keeperId: Long,
    val moved: Boolean,
    val members: List<Long>,
    val detailsFrom: Long,
)

/**
 * @property groups one per url the entries resolved to, in the order they first appear.
 * @property deferred entries left for the next run: their url is held by an entry merged elsewhere in this run, which
 *   is out of the library afterwards, so the next run merges into it.
 */
internal data class MigrationPlan(val groups: List<MergeGroup>, val deferred: Set<Long>)

/**
 * Decides what happens to [resolved] entries in the target source. [occupant] gives the id of the entry row already at
 * a url in the target source, in the library or not (a source has one row per url).
 *
 * Entries resolving to the same url, or to a url a row already holds, merge into one. A row holding a url stays the
 * keeper unless it moves away in the same run; urls swapped between entries move them all.
 */
internal fun planMigration(targetSource: Long, resolved: List<Resolved>, occupant: (String) -> Long?): MigrationPlan {
    val groups = LinkedHashMap<String, MutableList<Resolved>>()
    for (entry in resolved) {
        val url = entry.targetUrl ?: continue
        groups.getOrPut(url) { mutableListOf() } += entry
    }
    val groupOf = groups.flatMap { (url, entries) -> entries.map { it.mangaId to url } }.toMap()
    val occupants = groups.keys.associateWith(occupant)

    // The keeper of each group: the row holding its url, or its first entry moved there
    val keepers = HashMap<String, Keeper>()

    fun resolve(url: String, visiting: Set<String>): Keeper {
        keepers[url]?.let { return it }
        val first = groups.getValue(url).first().mangaId
        val held = occupants[url]
        val heldGroup = held?.let(groupOf::get)
        val keeper = when {
            held == null -> Keeper.Moved(first)
            heldGroup == null || heldGroup == url -> Keeper.Stays(held)
            // A cycle of urls swapped between entries: all of them move
            heldGroup in visiting -> if (groups.getValue(heldGroup).first().mangaId == held) {
                Keeper.Moved(first)
            } else {
                Keeper.Deferred
            }
            resolve(heldGroup, visiting + url) == Keeper.Moved(held) -> Keeper.Moved(first)
            else -> Keeper.Deferred
        }
        if (url !in visiting) keepers[url] = keeper
        return keeper
    }
    groups.keys.forEach { resolve(it, emptySet()) }

    // A cycle was resolved on the assumption that every group in it moves; defer any whose url isn't freed after all
    do {
        var changed = false
        for ((url, keeper) in keepers) {
            if (keeper !is Keeper.Moved) continue
            val held = occupants[url] ?: continue
            if (keepers[groupOf[held]] != Keeper.Moved(held)) {
                keepers[url] = Keeper.Deferred
                changed = true
            }
        }
    } while (changed)

    val plan = mutableListOf<MergeGroup>()
    val deferred = mutableSetOf<Long>()
    for ((url, entries) in groups) {
        val ids = entries.map { it.mangaId }
        when (val keeper = keepers.getValue(url)) {
            Keeper.Deferred -> deferred += ids
            is Keeper.Moved -> {
                val entry = entries.first()
                val moved = entry.sourceId != targetSource || entry.url != url
                plan += MergeGroup(url, keeper.id, moved, ids - keeper.id, keeper.id)
            }
            is Keeper.Stays -> plan += MergeGroup(
                url = url,
                keeperId = keeper.id,
                moved = false,
                members = ids - keeper.id,
                detailsFrom = if (keeper.id in ids) keeper.id else ids.first(),
            )
        }
    }
    return MigrationPlan(plan, deferred)
}

private sealed interface Keeper {
    data class Moved(val id: Long) : Keeper
    data class Stays(val id: Long) : Keeper
    data object Deferred : Keeper
}

/** A chapter's reading state. */
internal data class ChapterState(
    val id: Long,
    val url: String,
    val number: Double,
    val read: Boolean,
    val bookmark: Boolean,
    val lastPageRead: Int,
)

internal data class ChapterChange(val id: Long, val read: Boolean, val bookmark: Boolean, val lastPageRead: Int)

/**
 * The keeper's chapters with the reading state of the merged entries' chapters carried over: a chapter is read or
 * bookmarked when it is in any of them. Each merged entry's chapter is found by url, and by chapter number when that
 * entry has no chapter with the url (sources rarely share chapter urls). Only changed chapters are returned.
 */
internal fun mergeChapterStates(keeper: List<ChapterState>, merged: List<List<ChapterState>>): List<ChapterChange> =
    keeper.mapNotNull { chapter ->
        val matches = merged.flatMap { chapters ->
            chapters.filter { it.url == chapter.url }.ifEmpty {
                if (chapter.number >= 0) chapters.filter { it.number == chapter.number } else emptyList()
            }
        }
        val read = chapter.read || matches.any { it.read }
        val bookmark = chapter.bookmark || matches.any { it.bookmark }
        val lastPageRead = if (read) {
            chapter.lastPageRead
        } else {
            maxOf(chapter.lastPageRead, matches.maxOfOrNull { it.lastPageRead } ?: 0)
        }
        ChapterChange(chapter.id, read, bookmark, lastPageRead).takeIf {
            read != chapter.read || bookmark != chapter.bookmark || lastPageRead != chapter.lastPageRead
        }
    }
