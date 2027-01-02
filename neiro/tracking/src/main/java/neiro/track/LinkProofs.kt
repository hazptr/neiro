package neiro.track

import kotlinx.coroutines.flow.Flow
import logcat.LogPriority
import neiro.library.SeriesKey
import neiro.series.SeriesSettingStore
import neiro.series.StoredSet
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.track.model.Track

/** How it is known that an entry is the series, from best to worst. Stored by name. */
enum class Proof {
    /** The user linked, searched or ticked it. */
    HIS,

    /** An id the source names leads to it. */
    SOURCE_ID,

    /** It has the name and somebody who made it, and as many chapters as there may be. */
    NAME_AND_AUTHOR,
    NAME,
    ;

    /** It leads on to the user's other trackers by itself. */
    val isSure: Boolean get() = this <= SOURCE_ID
}

/**
 * How it is known that a link is right, for those whose id MangaBaka gave. A series setting ([TRACKERS_MATCHED]) names the
 * tracker and the entry, so one says nothing any more once its link is gone or leads to another entry, however that came
 * about. A link it doesn't name was made by the user's hand or an id of the source.
 */
class LinkProofs internal constructor(private val settings: SeriesSettingStore) {

    /** Emits at once and whenever a proof may be another. */
    fun changes(): Flow<Unit> = settings.changes()

    /** Those of [tracks], the links of [manga], whose id MangaBaka gave, by their trackers' ids. */
    fun among(manga: Manga, tracks: List<Track>): Set<Long> {
        val kept = of(manga)
        return tracks.filter { kept.proofOf(it) != null }.mapTo(HashSet()) { it.trackerId }
    }

    /** How it is known that each of [tracks], the links of [manga], is right, by their trackers' ids. */
    fun of(manga: Manga, tracks: List<Track>): Map<Long, Proof> {
        val kept = of(manga)
        val others = if (UNREADABLE in kept) Proof.NAME else Proof.HIS
        return tracks.associate { it.trackerId to (kept.proofOf(it) ?: others) }
    }

    /** [manga] was linked to an entry whose id MangaBaka gave, and which is the series by this [proof]. */
    fun add(manga: Manga, trackerId: Long, remoteId: Long, proof: Proof) =
        set(manga, without(manga, setOf(trackerId)) + "$trackerId:$remoteId:${proof.name}")

    fun remove(manga: Manga, trackerIds: Set<Long>) {
        if (of(manga).isNotEmpty()) set(manga, without(manga, trackerIds))
    }

    /** Gives [new] the proofs of [old], beside its own if it [keepsOwn] links. Part of the caller's database transaction. */
    suspend fun takeAlong(old: Manga, new: Manga, keepsOwn: Boolean) =
        settings.copy(SeriesKey.of(old), SeriesKey.of(new), TRACKERS_MATCHED) { own, its ->
            if (keepsOwn) encoded(namesIn(own) + namesIn(its)) else its ?: own
        }

    /** The worst there is for it, null without any. One of an earlier version has none, which counts as its name alone. */
    private fun Set<String>.proofOf(link: Track): Proof? {
        val name = "${link.trackerId}:${link.remoteId}"
        return filter { it == name || it.startsWith("$name:") }
            .maxOfOrNull { one -> Proof.entries.find { it.name == one.substringAfterLast(':') } ?: Proof.NAME }
    }

    private fun without(manga: Manga, trackerIds: Set<Long>): Set<String> =
        of(manga).filterTo(HashSet()) { it.substringBefore(':').toLongOrNull() !in trackerIds }

    private fun of(manga: Manga): Set<String> = try {
        namesIn(settings.read(SeriesKey.of(manga), TRACKERS_MATCHED))
    } catch (e: IllegalStateException) {
        logcat(LogPriority.ERROR, e) { "Tracking: no link is sure, as it can't be read how they were made" }
        setOf(UNREADABLE)
    }

    private fun set(manga: Manga, names: Set<String>) =
        settings.set(SeriesKey.of(manga), TRACKERS_MATCHED, encoded(names))

    companion object {
        /** Links MangaBaka gave the id of: a [StoredSet] of "tracker:entry:proof", until 0.21.3.51 without the proof. */
        const val TRACKERS_MATCHED = "trackers_matched"

        /** Stands for links nobody knows any more, so that none not named passes for the user's own. */
        private const val UNREADABLE = "?"

        /** [stored], the value of [TRACKERS_MATCHED], as it is kept: with one that can't be read no link is sure. */
        fun readStored(stored: String): String? = encoded(namesIn(stored))

        private fun namesIn(stored: String?): Set<String> =
            if (stored == null) emptySet() else StoredSet.decodeOrNull(stored) ?: setOf(UNREADABLE)

        private fun encoded(names: Set<String>): String? = names.ifEmpty { null }?.let(StoredSet::encode)
    }
}
