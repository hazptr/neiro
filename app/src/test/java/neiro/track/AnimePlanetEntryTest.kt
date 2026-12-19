package neiro.track

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class AnimePlanetEntryTest {

    private fun form(options: String, chapters: String, volumes: String = "", rating: String = "0") = """
        <form action="" class="myListBar manga30809" data-id="30809" data-mode="manga" id="manga30809394018">
            <select class="changeStatus">$options</select>
            <select data-eps="12" name="volumes" class="volumes"><option value="0">Vols</option>$volumes</select>
            <select data-eps="200" name="chapters" class="chapters">
                <option value="0">Chs</option><option value="56">56</option>$chapters
            </select>
            <div class="starrating"><div class="rateme r45" name="$rating"></div></div>
        </form>
    """.trimIndent()

    @Test
    fun `reads a listed entry`() {
        val html = form(
            options = """<option value="0">Remove</option><option value="1">Read</option>""" +
                """<option value="2" selected>Reading</option><option value="4">Want to Read</option>""",
            chapters = """<option value="57" selected="selected">57</option>""",
            rating = "4.5",
        )
        AnimePlanetApi.Entry.parse(html) shouldBe AnimePlanetApi.Entry(
            id = 30809,
            status = AnimePlanet.READING,
            chapters = 57,
            maxChapters = 200,
            volumes = 0,
            rating = 4.5,
            finished = true,
        )
    }

    @Test
    fun `reads an entry that isn't listed, of a series still releasing`() {
        val html = form(
            options = """<option value="0">Unread</option><option value="2">Reading</option>""",
            chapters = "",
        )
        AnimePlanetApi.Entry.parse(html) shouldBe AnimePlanetApi.Entry(
            id = 30809,
            status = 0,
            chapters = 0,
            maxChapters = 200,
            volumes = 0,
            rating = 0.0,
            finished = false,
        )
    }

    @Test
    fun `reads an entry counted in volumes`() {
        val html = form(
            options = """<option value="0">Remove</option><option value="5" selected>Stalled</option>""",
            chapters = "",
            volumes = """<option value="3" selected="selected">3</option>""",
        )
        val entry = AnimePlanetApi.Entry.parse(html)
        entry.volumes shouldBe 3
        entry.chapters shouldBe 0
    }
}
