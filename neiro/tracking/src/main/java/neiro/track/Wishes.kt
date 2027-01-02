package neiro.track

import kotlinx.coroutines.flow.Flow
import logcat.LogPriority
import neiro.library.SeriesKey
import neiro.series.SeriesSettingStore
import neiro.series.StoredSet
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.model.Manga

/**
 * What the user said about tracking a series: the trackers it is kept off, that it is private there, what he was asked,
 * the score he picked, and how far a list had it read that he waved off. Nobody else writes these settings. Where it can't be read what he kept a series off, it is
 * kept off all.
 */
class Wishes internal constructor(private val settings: SeriesSettingStore, private val logins: Logins) {

    /** Emits at once and whenever he may have said something else. */
    fun changes(): Flow<Unit> = settings.changes()

    // Where it isn't to go

    /** What keeps a series off trackers: those [named], and a private entry. */
    class LeftOut internal constructor(
        private val named: Set<String> = emptySet(),
        private val hasPrivateEntry: Boolean = false,
    ) {
        /** What it is put on has to be private. */
        val isPrivate: Boolean get() = hasPrivateEntry || PUBLIC in named

        /** It is kept off all trackers, also those he logs in to later. */
        val isEverywhere: Boolean get() = EVERYWHERE in named

        /** He took it off this one, or skipped it there. */
        fun names(trackerId: Long): Boolean = "$trackerId" in named

        /** Whether it may not go on this one, whose entries [can be private][canBePrivate]. */
        fun has(trackerId: Long, canBePrivate: Boolean): Boolean =
            isEverywhere || names(trackerId) || (isPrivate && !canBePrivate)
    }

    /** What keeps [manga] off trackers, with whether an entry of it [is private][hasPrivateEntry]. */
    fun leftOut(manga: Manga, hasPrivateEntry: Boolean = false) = LeftOut(named(SeriesKey.of(manga)), hasPrivateEntry)

    /** What keeps the series [key] off trackers. */
    fun leftOut(key: SeriesKey) = LeftOut(named(key))

    /** Keeps [manga] off the trackers with [ids]. */
    fun leaveOut(manga: Manga, ids: Set<Long>) = leaveOutOf(manga, ids.mapTo(HashSet()) { "$it" })

    /** Keeps [manga] off all trackers, also those he logs in to later. */
    fun leaveOutEverywhere(manga: Manga) = leaveOutOf(manga, logins.all().mapTo(HashSet()) { "${it.id}" } + EVERYWHERE)

    /**
     * What is added to [manga] by itself is private from now on, also on trackers he logs in to later, and those without
     * private entries are left out; or, not [isPrivate], no longer because he said so.
     */
    fun keepPrivate(manga: Manga, isPrivate: Boolean = true) {
        val named = named(SeriesKey.of(manga))
        store(manga, if (isPrivate) named + PUBLIC else named - PUBLIC)
    }

    /** He put [manga] on the trackers with [ids] himself, null for wherever it can be. */
    fun letIn(manga: Manga, ids: Set<Long>? = null) {
        val named = named(SeriesKey.of(manga)).ifEmpty { return }
        store(manga, if (ids == null) emptySet() else named - ids.mapTo(HashSet()) { "$it" } - EVERYWHERE)
    }

    private fun leaveOutOf(manga: Manga, trackers: Set<String>) {
        if (trackers.isNotEmpty()) store(manga, named(SeriesKey.of(manga)) + trackers)
    }

    private fun named(key: SeriesKey): Set<String> = try {
        leftOutIn(settings.read(key, TRACKERS_UNLINKED))
    } catch (e: IllegalStateException) {
        logcat(LogPriority.ERROR, e) { "Tracking: kept off all, as it can't be read where a series isn't to go" }
        UNREADABLE
    }

    private fun store(manga: Manga, named: Set<String>) =
        settings.set(SeriesKey.of(manga), TRACKERS_UNLINKED, encoded(named))

    // What he was asked

    /** What he was asked about a series, and what he said to that. */
    class Asked internal constructor(private val names: Set<String>) {
        /** None of what was found for it is the series. */
        val isGivenUp: Boolean get() = NONE in names

        /** The popup about it was there, in 0.21.3.48 and 49, which didn't count for each tracker. */
        val wasShown: Boolean get() = SHOWN in names

        /** The entries of MangaBaka he said the series isn't, by their ids there. */
        val isNot: Set<String> get() = names.filter { it.startsWith(NOT) }.mapTo(HashSet()) { it.removePrefix(NOT) }

        /** Whether he was asked about this tracker. */
        operator fun contains(trackerId: Long): Boolean = "$trackerId" in names
    }

    fun asked(manga: Manga) = Asked(askedIn(settings.get(SeriesKey.of(manga), TRACKING_ASKED)))

    /** He was asked about [manga] on the trackers with [ids], and isn't by itself again. */
    fun setAsked(manga: Manga, ids: Collection<Long>) = addAsked(manga, ids.map(Long::toString))

    /** [manga] is none of what was found for it, and isn't looked for by itself again. */
    fun giveUp(manga: Manga) = addAsked(manga, listOf(NONE))

    /** [manga] isn't the entry [id] of MangaBaka. */
    fun itIsNot(manga: Manga, id: String) = addAsked(manga, listOf(NOT + id))

    private fun addAsked(manga: Manga, names: List<String>) {
        val key = SeriesKey.of(manga)
        settings.set(key, TRACKING_ASKED, encoded(askedIn(settings.get(key, TRACKING_ASKED)) + names))
    }

    /** The score he picked for [manga], of 10. */
    fun score(manga: Manga): Int? = settings.get(SeriesKey.of(manga), TRACKING_SCORE)?.toIntOrNull()

    fun setScore(manga: Manga, points: Int?) = settings.set(SeriesKey.of(manga), TRACKING_SCORE, points?.toString())

    /** The chapter a list has [manga] read to that he didn't want marked here. */
    fun wavedOff(manga: Manga): Double? = settings.get(SeriesKey.of(manga), TRACKING_WAVED_OFF)?.toDoubleOrNull()

    fun waveOff(manga: Manga, chapter: Double) = settings.set(SeriesKey.of(manga), TRACKING_WAVED_OFF, "$chapter")

    // Along to another source

    /** What a series was kept off before it got what he said of another, its [own], and is [now]. */
    class Taken(val own: LeftOut, val now: LeftOut)

    /**
     * Gives [new] what he said of [old] too: kept off a tracker or private on either side it stays so. An entry of
     * [new] is private if [hasPrivateEntry]. With [keepsOwn] its own score stays. Part of the caller's database transaction.
     */
    suspend fun takeAlong(old: Manga, new: Manga, keepsOwn: Boolean, hasPrivateEntry: Boolean): Taken {
        val from = SeriesKey.of(old)
        val to = SeriesKey.of(new)
        var before = emptySet<String>()
        var now = emptySet<String>()
        settings.copy(from, to, TRACKERS_UNLINKED) { own, its ->
            before = leftOutIn(own)
            now = before + leftOutIn(its)
            encoded(now)
        }
        // Asked about a tracker for either, he isn't asked again
        settings.copy(from, to, TRACKING_ASKED) { own, its -> encoded(askedIn(own) + askedIn(its)) }
        settings.copy(from, to, TRACKING_SCORE) { own, its -> if (keepsOwn) own ?: its else its ?: own }
        settings.copy(from, to, TRACKING_WAVED_OFF) { own, its -> if (keepsOwn) own ?: its else its ?: own }
        return Taken(own = LeftOut(before), now = LeftOut(now, hasPrivateEntry))
    }

    companion object {
        /** Trackers a series is kept off: a [StoredSet] of their ids, [EVERYWHERE] and [PUBLIC]. */
        const val TRACKERS_UNLINKED = "trackers_unlinked"

        /** A [StoredSet] of the ids of the trackers he was asked about, [NONE], [SHOWN] and [NOT] with an id. */
        const val TRACKING_ASKED = "tracking_asked"
        const val TRACKING_SCORE = "tracking_score"
        const val TRACKING_WAVED_OFF = "tracking_waved_off"

        /** All trackers there will ever be. */
        private const val EVERYWHERE = "all"

        /** All without private entries. Any other gets a private one. */
        private const val PUBLIC = "public"
        private const val NONE = "none"
        private const val SHOWN = "shown"

        /** Before the id of an entry of MangaBaka that the series isn't. */
        private const val NOT = "not:"

        /** What stands for something that can't be read. */
        private val UNREADABLE = setOf(EVERYWHERE, PUBLIC)

        /** [stored], the value of [TRACKERS_UNLINKED], as it is kept: one that can't be read keeps the series off all. */
        fun readLeftOut(stored: String): String? = encoded(leftOutIn(stored))

        private fun leftOutIn(stored: String?): Set<String> =
            if (stored == null) emptySet() else StoredSet.decodeOrNull(stored) ?: UNREADABLE

        private fun askedIn(stored: String?): Set<String> = stored?.let(StoredSet::decode).orEmpty()

        private fun encoded(names: Set<String>): String? = names.ifEmpty { null }?.let(StoredSet::encode)
    }
}
