package neiro.details

import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import eu.kanade.tachiyomi.data.cache.CoverCache
import eu.kanade.tachiyomi.network.HttpException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import logcat.LogPriority
import mihon.core.metro.AppCoroutineScope
import neiro.covers.LinkedCoversWorker
import neiro.covers.NoPicture
import neiro.covers.loadInGroups
import neiro.network.NetworkErrors
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import tachiyomi.core.common.util.system.logcat
import kotlin.time.Duration.Companion.minutes

@ContributesTo(AppScope::class)
interface LinkedCoversGraph {
    val linkedCovers: LinkedCovers
}

/**
 * Loads the covers the user gave that series have only the link of: those of a backup, and of a series that was out of
 * the library. What is left to load is what the store and the covers say, so it goes on wherever it was ended.
 */
@Inject
class LinkedCovers(
    private val edits: SeriesEditStore,
    private val pictures: SeriesPictures,
    private val coverCache: CoverCache,
    private val gone: GoneCovers,
    @AppCoroutineScope private val scope: CoroutineScope,
) {
    suspend fun isAnyMissing(): Boolean = missing().isNotEmpty()

    private suspend fun missing(): Map<Long, Edit<String>> {
        val gone = gone.links()
        return edits.covers().filter { (id, link) -> link.value !in gone && !coverCache.hasCustomCover(id) }
    }

    /**
     * The sources [new] are there now: has the covers of the user's own server loaded that one of them has the login for.
     * The others need no source, and what loads or waits is left alone for them.
     */
    @IgnorableReturnValue
    fun onSources(context: Context, new: Set<Long>): Job = scope.launch {
        if (missing().values.any { pictures.isServedBy(new, it) }) LinkedCoversWorker.startSoon(context)
    }

    /** Asks once for each, two at a time from one site. False when some may load another time. */
    suspend fun load(): Boolean {
        val asked = HashSet<Pair<Long, Edit<String>>>()
        var isAllDone = true
        while (true) {
            // Some may have come since
            val next = missing().toList().filter(asked::add).ifEmpty { return isAllDone }
                // Those that fail each time aren't always the first, after which the others of their site aren't asked for
                .shuffled()
            val sites = next.groupBy { (_, link) -> link.value.toHttpUrlOrNull()?.host }
            loadInGroups(sites.values.toList(), SITES) { (id, link) ->
                val failure = failureOf(id, link)
                if (failure == Failure.FOR_NOW) isAllDone = false
                if (failure == Failure.GONE) gone.add(link.value)
                // Its site answers all the same
                failure == null || failure == Failure.GONE
            }
        }
    }

    /** [REFUSED]: not in this run any more. [GONE]: see [GoneCovers]. */
    private enum class Failure { FOR_NOW, REFUSED, GONE }

    private suspend fun failureOf(id: Long, link: Edit<String>): Failure? = try {
        if (withTimeoutOrNull(TIMEOUT) { pictures.load(id, link) } == null) Failure.FOR_NOW else null
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive()
        // An extension's client throws what it likes
        logcat(LogPriority.WARN, e) { "The cover of series $id didn't load" }
        when {
            e is NoPicture || (e is HttpException && e.code in NOT_THERE) -> Failure.GONE
            if (e is HttpException) e.code == 429 || e.code >= 500 else NetworkErrors.isUnreached(e) -> Failure.FOR_NOW
            else -> Failure.REFUSED
        }
    }

    private companion object {
        /** Each may hold two pictures in memory. */
        const val SITES = 3
        val NOT_THERE = setOf(404, 410)
        val TIMEOUT = 1.minutes
    }
}
