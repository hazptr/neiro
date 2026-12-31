package neiro.library

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import neiro.db.TestDatabase
import neiro.details.Edit
import neiro.library.DetailFilter.Value
import neiro.series.FakeSharedPreferences
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.core.common.preference.TriState
import tachiyomi.domain.library.model.LibrarySort
import tachiyomi.domain.manga.model.ContentRating
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaRating

class DetailFilterTest {

    private val test = TestDatabase()
    private val filter = DetailFilter(AndroidPreferenceStore(FakeSharedPreferences()), test.db, test.edits)
    private val teen = Value.Ages(ContentRating.Teen)
    private val mature = Value.Ages(ContentRating.Mature)
    private val korean = Value.Language("ko")

    @AfterEach
    fun close() {
        HiddenSeries.reset()
        test.close()
    }

    private suspend fun series(
        id: Long,
        rating: Int?,
        language: String?,
        score: Int? = null,
        favorite: Boolean = true,
    ) {
        test.manga(id, favorite = favorite)
        val _ = test.exec(
            "UPDATE manga SET remote_content_rating = ?, remote_original_language = ?, remote_rating = ? WHERE id = ?",
            rating?.toLong(),
            language,
            score?.let { """{"score":$it}""" },
            id,
        )
    }

    private fun manga(rating: ContentRating?, language: String?) =
        Manga.create().copy(contentRating = rating, originalLanguage = language)

    @Test
    fun `only what the library has more than one of is offered, without what is hidden`() = runBlocking<Unit> {
        HiddenSeries.publish(setOf(5L), setOf(5L))
        series(1, rating = 1, language = "ko")
        series(2, rating = null, language = "ko-KR", score = 0)
        series(3, rating = 2, language = "all")
        series(4, rating = 3, language = "ja", score = 80, favorite = false)
        series(5, rating = 3, language = "ja", score = 80)
        filter.offer() shouldBe DetailFilter.Offer(listOf(teen, mature), hasScores = false)
        HiddenSeries.publish(emptySet(), emptySet())
        filter.offer().values.toSet() shouldBe
            setOf(teen, mature, Value.Ages(ContentRating.Adults), korean, Value.Language("ja"))
        filter.offer().hasScores shouldBe true
    }

    @Test
    fun `any of the wanted ages, all kinds, and nothing left out`() = runBlocking<Unit> {
        filter.set(teen, TriState.ENABLED_IS)
        filter.set(mature, TriState.ENABLED_IS)
        filter.set(korean, TriState.ENABLED_NOT)
        val rules = filter.rules.first()
        rules.states shouldBe
            mapOf(teen to TriState.ENABLED_IS, mature to TriState.ENABLED_IS, korean to TriState.ENABLED_NOT)
        rules.shows(manga(ContentRating.Teen, "ja")) shouldBe true
        rules.shows(manga(ContentRating.Mature, null)) shouldBe true
        rules.shows(manga(ContentRating.Mature, "ko-KR")) shouldBe false
        rules.shows(manga(null, "ja")) shouldBe false
    }

    @Test
    fun `turned off it shows everything`() = runBlocking<Unit> {
        filter.set(korean, TriState.ENABLED_IS)
        filter.rules.first().shows(manga(null, null)) shouldBe false
        filter.set(korean, TriState.ENABLED_NOT)
        filter.rules.first().shows(manga(null, null)) shouldBe true
        filter.set(korean, TriState.DISABLED)
        filter.rules.first() shouldBe DetailFilter.Rules()
        filter.rules.first().shows(manga(null, "ko")) shouldBe true
    }

    @Test
    fun `series without a score come last both ways`() {
        val scores = listOf(null, 40, 0, 100, 87)
        fun sorted(isAscending: Boolean): List<Int?> {
            val up = Comparator<Manga> { a, b -> compareScores(a, b, isAscending) }
            return scores.map { score -> Manga.create().copy(rating = score?.let(::MangaRating)) }
                .sortedWith(if (isAscending) up else up.reversed()).map { it.rating?.score }
        }
        sorted(isAscending = true) shouldBe listOf(40, 87, 100, null, 0)
        sorted(isAscending = false) shouldBe listOf(100, 87, 40, null, 0)
    }

    @Test
    fun `the sort is kept as Mihon keeps its own`() {
        val sort = LibrarySort(LibrarySort.Type.Score, LibrarySort.Direction.Descending)
        LibrarySort.valueOf(sort.flag) shouldBe sort
        LibrarySort.deserialize(sort.serialize()) shouldBe sort
        LibrarySort.types.map { it.flag }.distinct().size shouldBe LibrarySort.types.size
    }

    @Test
    fun `what the user edited is offered, not what the source says`() = runBlocking<Unit> {
        HiddenSeries.publish(emptySet(), emptySet())
        series(1, rating = 1, language = null, score = 80)
        series(2, rating = 2, language = null)
        series(3, rating = null, language = null)
        test.exec("UPDATE manga SET remote_memo = CAST('{}' AS BLOB)")
        test.edits.change(1) { it.copy(contentRating = Edit(null), score = Edit(null)) }
        test.edits.change(3) { it.copy(contentRating = Edit(ContentRating.Teen)) }
        filter.offer() shouldBe DetailFilter.Offer(listOf(mature, teen), hasScores = false)
        test.edits.change(3) { it.copy(score = Edit(60)) }
        filter.offer().hasScores shouldBe true
    }
}
