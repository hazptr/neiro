package neiro.details

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import eu.kanade.tachiyomi.data.cache.CoverCache
import eu.kanade.tachiyomi.network.HttpException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import logcat.LogPriority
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
) {
    suspend fun isAnyMissing(): Boolean = missing().isNotEmpty()

    private suspend fun missing() = edits.covers().filterKeys { !coverCache.hasCustomCover(it) }

    /** Asks once for each, two at a time from one site. False when some may load another time. */
    suspend fun load(): Boolean {
        val asked = HashSet<Pair<Long, Edit<String>>>()
        var isAllDone = true
        while (true) {
            // Some may have come since
            val next = missing().toList().filter(asked::add).ifEmpty { return isAllDone }
            val sites = next.groupBy { (_, link) -> link.value.toHttpUrlOrNull()?.host }
            loadInGroups(sites.values.toList(), SITES) { (id, link) ->
                val failure = failureOf(id, link)
                if (failure == Failure.FOR_NOW) isAllDone = false
                failure == null
            }
        }
    }

    private enum class Failure { FOR_NOW, FOR_GOOD }

    private suspend fun failureOf(id: Long, link: Edit<String>): Failure? = try {
        if (withTimeoutOrNull(TIMEOUT) { pictures.load(id, link) } == null) Failure.FOR_NOW else null
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive()
        // An extension's client throws what it likes
        logcat(LogPriority.WARN, e) { "The cover of series $id didn't load" }
        val isForNow = if (e is HttpException) e.code == 429 || e.code >= 500 else NetworkErrors.isUnreached(e)
        if (isForNow) Failure.FOR_NOW else Failure.FOR_GOOD
    }

    private companion object {
        /** Each may hold two pictures in memory. */
        const val SITES = 3
        val TIMEOUT = 1.minutes
    }
}
