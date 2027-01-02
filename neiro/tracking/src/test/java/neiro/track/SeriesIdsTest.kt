package neiro.track

import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.MangaTracker.AniList
import tachiyomi.domain.manga.model.MangaTracker.Comick
import tachiyomi.domain.manga.model.MangaTracker.Kitsu
import tachiyomi.domain.manga.model.MangaTracker.MyAnimeList

class SeriesIdsTest {

    @Test
    fun `an entry it is linked to counts like one its source names`() {
        SeriesIds(emptyMap(), mapOf(AniList to "5")).all shouldBe mapOf(AniList to "5")
        val both = SeriesIds(mapOf(AniList to "5", Kitsu to "3"), mapOf(AniList to "5", MyAnimeList to "6"))
        both.all shouldBe mapOf(AniList to "5", Kitsu to "3", MyAnimeList to "6")
        both.named shouldBe mapOf(AniList to "5", Kitsu to "3")
        both.areOfTwo shouldBe false
    }

    @Test
    fun `where the source names another entry only the link counts`() {
        val ids = SeriesIds(mapOf(AniList to "5", Kitsu to "3"), mapOf(AniList to "7"))
        ids.areOfTwo shouldBe true
        ids.named.shouldBeEmpty()
        ids.all shouldBe mapOf(AniList to "7")
    }

    @Test
    fun `an entry on Comick may have another id than sources give`() {
        SeriesIds(mapOf(Comick to "harbour"), mapOf(Comick to "x1")).areOfTwo shouldBe false
    }
}
