package neiro.names

import android.app.Application
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import eu.kanade.tachiyomi.data.track.model.TrackSearch
import eu.kanade.tachiyomi.source.model.MangasPage
import kotlinx.coroutines.CancellationException
import logcat.LogPriority
import mihon.core.metro.metroGraph
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * Searches for a series by its title and, where nothing found has one of its names, by its other names. A series
 * without other names is searched for once, as Mihon does.
 */
object SearchByName {

    /** How many other names are tried. */
    private const val MOST = 3

    /** What a tracker finds for [query]: by the other names too when that is the title of the series [mangaId]. */
    suspend fun tracks(
        mangaId: Long,
        query: String,
        search: suspend (String) -> List<TrackSearch>,
    ): List<TrackSearch> {
        val manga = Injekt.get<Application>().metroGraph<NamesGraph>().getManga.await(mangaId)
        return all(manga?.takeIf { it.title == query }, query, TrackSearch::title, search)
    }

    /** What a source finds for [query]: by the other names of [manga] too when that is its title. */
    suspend fun page(manga: Manga?, query: String, search: suspend (String) -> MangasPage): MangasPage =
        MangasPage(all(manga?.takeIf { it.title == query }, query, { it.title }) { search(it).mangas }, false)

    /** The entry [search] picks for [manga]: by another name only one that has a name of the series. */
    suspend fun one(manga: Manga, search: suspend (String) -> Manga?): Manga? {
        val keys = SeriesName.all(manga).mapTo(HashSet(), SeriesName::key)
        return all(manga, manga.title, Manga::title) { name ->
            listOfNotNull(search(name)?.takeIf { name == manga.title || SeriesName.key(it.title) in keys })
        }.firstOrNull()
    }

    internal suspend fun <T> all(
        manga: Manga?,
        query: String,
        nameOf: (T) -> String,
        search: suspend (String) -> List<T>,
    ): List<T> {
        val found = search(query)
        val names = manga?.let(SeriesName::all).orEmpty()
        if (names.size < 2) return found
        val keys = names.mapTo(HashSet(), SeriesName::key)
        fun List<T>.hasIt() = any { SeriesName.key(nameOf(it)) in keys }
        if (found.hasIt()) return found
        val all = found.toMutableList()
        for (name in names.drop(1).take(MOST)) {
            val more = try {
                search(name)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logcat(LogPriority.WARN, e) { "Searching by another name failed" }
                break
            }
            if (more.hasIt()) return more + all
            all += more
        }
        return all
    }
}

@ContributesTo(AppScope::class)
interface NamesGraph {
    val getManga: GetManga
}
