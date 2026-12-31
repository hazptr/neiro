package neiro.tray

import android.content.Context
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import eu.kanade.presentation.manga.DownloadAction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import mihon.core.metro.AppCoroutineScope
import neiro.data.db.NeiroDb
import neiro.downloads.SeriesDownloads
import neiro.gestures.GesturePreferences
import neiro.live.LiveSeries
import neiro.live.SeriesPlace
import neiro.live.SeriesPlaces
import neiro.place.SeriesStand
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.model.legacyLang
import tachiyomi.domain.source.service.SourceManager

/** Keeps the open tray and its series' place, as long as the screen it is on. */
@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
class TrayViewModel(
    private val places: SeriesPlaces,
    private val downloads: SeriesDownloads,
    private val db: NeiroDb,
    private val sourceManager: SourceManager,
    private val gestures: GesturePreferences,
    @AppCoroutineScope private val appScope: CoroutineScope,
) : ViewModel() {

    val state = TrayState<SeriesPlace>()

    private var place: SeriesPlace? = null
    private var details: TrayDetails? = null

    /** Follows the series [mangaId] in place of the last one, its page [width] pixels wide. */
    fun show(mangaId: Long, width: Int): SeriesPlace {
        stop()
        return places.follow(mangaId, viewModelScope, width, PAGES).also { place = it }
    }

    /** What there is to say of the series [mangaId], as it changes. */
    fun series(mangaId: Long): Flow<TraySeries> = db.followed("history", "chapter", "manga").mapNotNull {
        val manga = places.loaders.getManga.await(mangaId) ?: return@mapNotNull null
        val counts = places.reader.counts(manga)
        val lastRead = db.query("SELECT MAX(read_at) FROM history WHERE manga_id = ? AND read_at > 0", mangaId) {
            getLong(0)
        }.single()
        val language = sourceManager.getOrStub(manga.source).legacyLang
        TraySeries(manga, counts.read.toInt(), counts.total.toInt(), lastRead, language, isPaged(manga))
    }.flowOn(Dispatchers.IO)

    fun isPaged(manga: Manga): Boolean = places.loaders.pageByPage.isPaged(manga)

    /** Asks the source of [manga] for what isn't stored of it. */
    fun details(manga: Manga): TrayDetails {
        details?.stop()
        return TrayDetails(
            series = { LiveSeries(manga.id, sourceManager.getOrStub(manga.source), places.loaders) },
            context = places.loaders.context,
            within = viewModelScope,
        ).also { details = it }
    }

    /** Asks for nothing any more. */
    fun stop() {
        place?.close()
        place = null
        details?.stop()
        details = null
    }

    /** Opens the reader where the series [mangaId] goes on or starts, or does [otherwise] when it does neither. */
    fun read(context: Context, mangaId: Long, otherwise: () -> Unit) {
        viewModelScope.launch {
            val place = places.follow(mangaId, this, width = 1, shows = emptySet())
            when (snapshotFlow { place.stand }.filterNotNull().first().kind) {
                SeriesStand.Kind.MIDDLE, SeriesStand.Kind.NOT_STARTED -> place.read(context)
                else -> otherwise()
            }
            place.close()
        }
    }

    /** Does what a double tap on a cover is set to; [openPage] opens the page of the series [mangaId]. */
    fun twice(context: Context, mangaId: Long, openPage: () -> Unit) {
        gestures.doubleTapCover.get()
            .pick(select = null, page = openPage, read = { read(context, mangaId, openPage) })
            ?.invoke()
    }

    fun download(manga: Manga, action: DownloadAction) {
        appScope.launch { downloads.start(manga, action) }
    }

    private companion object {
        /** A series not started shows text: first pages are mostly covers again, or credits. */
        val PAGES = setOf(SeriesStand.Kind.MIDDLE, SeriesStand.Kind.UP_TO_DATE, SeriesStand.Kind.FINISHED)
    }
}
