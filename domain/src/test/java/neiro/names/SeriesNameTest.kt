package neiro.names

import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import neiro.details.Edit
import neiro.details.SeriesEdits
import neiro.details.edited
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaTracker
import kotlin.time.Instant

class SeriesNameTest {

    @Test
    fun `without notes on the edition a title stays as it is written`() {
        SeriesName.withoutEdition("Harbour: The Pier! (Official Colored) ") shouldBe "Harbour: The Pier!"
        SeriesName.withoutEdition("Harbour (Season 2)") shouldBe "Harbour (Season 2)"
        SeriesName.withoutEdition("(Official)") shouldBe "(Official)"
    }

    @Test
    fun `case, accents, punctuation and edition notes don't matter`() {
        val key = SeriesName.key("The Baker's Étude × Rain")
        listOf(
            "the bakers etude x rain (Official)",
            "The Baker’s Etude X-Rain [Full Color]",
            "THE BAKERS ETUDE X RAIN!",
        )
            .forEach { SeriesName.key(it) shouldBe key }
        SeriesName.key("パン屋の夢") shouldNotBe SeriesName.key("バン屋の夢")
    }

    @Test
    fun `sequels, seasons and other notes stay apart`() {
        listOf("Lantern Road 2", "Lantern Road Season 2", "Lantern Road (Side Story)", "Lantern Road: Zero").forEach {
            SeriesName.key(it) shouldNotBe SeriesName.key("Lantern Road")
        }
    }

    @Test
    fun `a title without letters is its own name`() {
        SeriesName.key("!?") shouldBe "!?"
        SeriesName.isNamedAfter("Lantern Road", "!?") shouldBe false
    }

    @Test
    fun `spin-offs have the whole name in them`() {
        SeriesName.isNamedAfter("Lantern Road: The Early Years", "Lantern Road") shouldBe true
        SeriesName.isNamedAfter("Tales of Lantern Road", "Lantern Road") shouldBe true
        SeriesName.isNamedAfter("Lantern Roads", "Lantern Road") shouldBe false
        SeriesName.isNamedAfter("Lantern", "Lantern Road") shouldBe false
        SeriesName.isNamedAfter("Baker 2", "Baker") shouldBe true
        SeriesName.isNamedAfter("The Last Baker", "Baker") shouldBe false
    }

    private fun manga(title: String, vararg others: String, trackers: Map<MangaTracker, String> = emptyMap()) =
        Manga.create().copy(title = title, altTitles = others.toList(), trackers = trackers)

    @Test
    fun `all names start with the title, then those in its letters, each once`() {
        SeriesName.all(manga("Lantern Road", "灯りの道", "lantern road", " Lamp Street ", "")) shouldBe
            listOf("Lantern Road", "Lamp Street", "灯りの道")
        SeriesName.all(manga("Rain")) shouldBe listOf("Rain")
    }

    @Test
    fun `a series is found by a part of any other name`() {
        val manga = manga("Lantern Road", "Lamp Street", "طريق الفوانيس")
        SeriesName.hasOther(manga, "lamp") shouldBe true
        SeriesName.hasOther(manga, "الفوانيس") shouldBe true
        SeriesName.hasOther(manga, "lantern") shouldBe false
        SeriesName.hasOther(manga("Lantern Road"), "") shouldBe false
    }

    @Test
    fun `entries go together by a name, a tracker's id, or by way of a third`() {
        val ids = mapOf(MangaTracker.AniList to "12")
        val entries = listOf(
            manga("Lantern Road"),
            manga("Rain", trackers = ids),
            manga("Lamp Street"),
            manga("Regen", trackers = ids),
            manga("LANTERN ROAD!", "Lamp Street"),
            manga("Rain 2", trackers = mapOf(MangaTracker.Kitsu to "12")),
        )
        SeriesName.groupSame(entries, SeriesName::keys).map { group -> group.map { it.title } } shouldBe listOf(
            listOf("Lantern Road", "Lamp Street", "LANTERN ROAD!"),
            listOf("Rain", "Regen"),
            listOf("Rain 2"),
        )
    }

    @Test
    fun `the source's title comes right after the one the user gave`() {
        val edited = manga("Lantern Road", "灯りの道", "Lamp Street").copy(favoriteAt = Instant.fromEpochSeconds(1))
            .edited(SeriesEdits(title = Edit("Road of Lamps")))
        SeriesName.all(edited) shouldBe listOf("Road of Lamps", "Lantern Road", "Lamp Street", "灯りの道")
        SeriesName.hasOther(edited, "lantern") shouldBe true
        (SeriesName.key("Lantern Road") in SeriesName.keys(edited)) shouldBe true
    }
}
