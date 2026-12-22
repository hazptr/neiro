package neiro.library

import android.app.Application
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import eu.kanade.tachiyomi.data.download.DownloadManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import mihon.core.metro.metroGraph
import neiro.data.db.NeiroDb
import tachiyomi.domain.manga.interactor.GetLibraryManga
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/** Stats' totals without the series hidden now, like the rest of Stats ([HiddenSeries.awaitVisible]). */
object HiddenStats {

    private val graph: HiddenStatsGraph by lazy { Injekt.get<Application>().metroGraph<HiddenStatsGraph>() }

    /** [total], the read time of every series, without the hidden series'; 0 while the locks stay unknown. */
    suspend fun readDuration(total: Long): Long {
        val hidden = HiddenSeries.awaitHidden() ?: return 0
        if (hidden.isEmpty()) return total
        val bySeries = withContext(Dispatchers.IO) {
            graph.db.query("SELECT manga_id, sum(read_duration) FROM history GROUP BY manga_id") {
                getLong(0)!! to getLong(1)!!
            }
        }
        return without(total, bySeries, hidden)
    }

    /** [total], the downloaded chapters of every series, without the hidden series'; 0 while the locks stay unknown. */
    suspend fun downloadCount(total: Int): Int {
        val hidden = HiddenSeries.awaitHidden() ?: return 0
        if (hidden.isEmpty()) return total
        val manga = graph.getLibraryManga.await().map { it.manga }.filter { it.id in hidden }.distinctBy { it.id }
        val counts = graph.downloadManager.getDownloadCounts(manga)
        return without(total.toLong(), counts.map { (id, count) -> id to count.toLong() }, hidden).toInt()
    }

    /** [total] less the amounts in [bySeries] (series id to amount) of the [hidden] series, never below 0. */
    fun without(total: Long, bySeries: List<Pair<Long, Long>>, hidden: Set<Long>): Long =
        (total - bySeries.sumOf { (id, amount) -> if (id in hidden) amount else 0L }).coerceAtLeast(0)
}

@ContributesTo(AppScope::class)
interface HiddenStatsGraph {
    val db: NeiroDb
    val getLibraryManga: GetLibraryManga
    val downloadManager: DownloadManager
}
