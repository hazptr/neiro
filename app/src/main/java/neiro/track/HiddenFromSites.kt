package neiro.track

import dev.zacsweers.metro.Inject
import eu.kanade.domain.source.interactor.GetIncognitoState
import eu.kanade.domain.source.service.SourcePreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import neiro.library.HiddenSeries
import tachiyomi.domain.manga.model.Manga
import tachiyomi.source.local.isLocal

/** Which series no site is told of by itself: those that are Local, locked or in incognito. Lists are often public. */
@Inject
class HiddenFromSites(private val incognito: GetIncognitoState, private val sourcePreferences: SourcePreferences) {
    suspend fun isHidden(manga: Manga): Boolean =
        manga.isLocal() || shown(listOf(manga), { it.id }, { it.source }).isEmpty()

    /** Emits at once and whenever [shown] may leave out others. */
    val changes: Flow<Unit> get() = combine(
        HiddenSeries.locked,
        incognito.subscribe(null),
        sourcePreferences.incognitoExtensions.changes(),
    ) { _, _, _ -> }

    /** Those of [items] whose series, by its id and source, is neither locked nor in incognito. */
    suspend fun <T> shown(items: List<T>, mangaId: (T) -> Long, sourceId: (T) -> Long): List<T> {
        val isIncognito = HashMap<Long, Boolean>()
        return HiddenSeries.awaitNotifiable(items, mangaId)
            .filterNot { item -> sourceId(item).let { isIncognito.getOrPut(it) { incognito.await(it) } } }
    }
}
