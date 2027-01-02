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

    @Test
    fun `an entry found by a link is as sure as that, and no surer on the next tracker`() {
        val entry = mapOf(AniList to "5", Kitsu to "3", MyAnimeList to "6")
        fun by(proof: Proof) = SeriesIds(emptyMap(), mapOf(Kitsu to "3"), mapOf(Kitsu to proof)).proofOf(entry)
        Proof.entries.forEach { by(it) shouldBe it }

        // What his own link or the source's id leads to too is that sure
        val kitsu = mapOf(Kitsu to Proof.NAME)
        SeriesIds(emptyMap(), mapOf(Kitsu to "3", AniList to "5"), kitsu).proofOf(entry) shouldBe Proof.HIS
        SeriesIds(mapOf(AniList to "5"), mapOf(Kitsu to "3"), kitsu).proofOf(entry) shouldBe Proof.SOURCE_ID
        // His link is of another
        SeriesIds(emptyMap(), mapOf(Kitsu to "3", AniList to "9"), kitsu).proofOf(entry) shouldBe Proof.NAME
    }
}
