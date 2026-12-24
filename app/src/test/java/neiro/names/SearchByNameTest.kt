package neiro.names

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.Manga
import java.io.IOException

class SearchByNameTest {

    private val manga =
        Manga.create().copy(title = "Lantern Road", altTitles = listOf("Lamp Street", "Lights", "Way", "Path", "Lane"))
    private val asked = ArrayList<String>()

    private fun search(manga: Manga?, found: Map<String, List<String>>) = runBlocking {
        SearchByName.all(manga, "Lantern Road", { it }) { name: String ->
            asked += name
            found[name] ?: throw IOException()
        }
    }

    @Test
    fun `found by its title, no other name is searched for`() {
        search(manga, mapOf("Lantern Road" to listOf("Rain", "Lamp Street"))) shouldBe listOf("Rain", "Lamp Street")
        asked shouldBe listOf("Lantern Road")
    }

    @Test
    fun `what another name finds comes first when that is it`() {
        search(manga, mapOf("Lantern Road" to listOf("Rain"), "Lamp Street" to listOf("LAMP STREET"))) shouldBe
            listOf("LAMP STREET", "Rain")
        asked shouldBe listOf("Lantern Road", "Lamp Street")
    }

    @Test
    fun `three other names at most, and none after a failure`() {
        val none = emptyList<String>()
        val nothing = mapOf("Lantern Road" to none, "Lamp Street" to none, "Lights" to listOf("Rain"), "Way" to none)
        search(manga, nothing + ("Path" to none)) shouldBe listOf("Rain")
        asked shouldBe nothing.keys.toList()
        asked.clear()
        search(manga, nothing - "Lights") shouldBe none
        asked shouldBe listOf("Lantern Road", "Lamp Street", "Lights")
    }

    @Test
    fun `without other names it is one search`() {
        search(null, mapOf("Lantern Road" to emptyList())) shouldBe emptyList()
        search(manga.copy(altTitles = emptyList()), mapOf("Lantern Road" to emptyList())) shouldBe emptyList()
        asked shouldBe listOf("Lantern Road", "Lantern Road")
    }

    @Test
    fun `a migration takes an entry found by another name only when it has a name of the series`() = runBlocking<Unit> {
        fun entry(title: String) = Manga.create().copy(title = title)
        SearchByName.one(manga) { if (it == "Lights") entry("Way") else null }?.title shouldBe "Way"
        SearchByName.one(manga) { if (it == "Lights") entry("Rain") else null } shouldBe null
        SearchByName.one(manga) { if (it == "Lantern Road") entry("Rain") else null }?.title shouldBe "Rain"
    }
}
