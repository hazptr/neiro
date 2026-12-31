package neiro.home

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import neiro.place.PlaceReader
import neiro.story.SeriesModels
import tachiyomi.domain.manga.interactor.GetManga

@ContributesTo(AppScope::class)
interface HomeGraph {
    val homeData: HomeData
    val savedPages: SavedPages
    val getManga: GetManga
    val placeReader: PlaceReader
    val seriesModels: SeriesModels
}
