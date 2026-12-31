package neiro.details

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.ExternalLink
import tachiyomi.domain.manga.model.ExtraInfo

class ListFieldTest {

    private val field = ListField.Genre
    private val given = listOf("Drama", "Slow", "Quiet")
    private val none = ListEdit<String>()
    private val tracker = Origin.tracker(2)

    /** The list as its page has it: those out in brackets, own ones with a star. */
    private fun page(edit: ListEdit<String>, given: List<String> = this.given) = field.lines(given, edit)
        .joinToString(" ") { line ->
            (
                line.value + if (line.own ==
                    null
                ) {
                    ""
                } else {
                    "*"
                }
                ).let { if (line.isOn) it else "($it)" }
        }

    @Test
    fun `what is taken out stays in its place, one step from coming back`() {
        val out = field.takeOut(given, none, "Slow")
        page(out) shouldBe "Drama (Slow) Quiet"
        field.shown(given, out) shouldBe listOf("Drama", "Quiet")
        field.bringBack(given, out, "Slow") shouldBe none
        // By its word, whoever sends it
        page(out, listOf("slow", "New")) shouldBe "(slow) New"
    }

    @Test
    fun `own ones come first and are there once`() {
        val added = field.add(given, none, listOf("Night", " drama ", "", "night"), tracker)
        page(added) shouldBe "Night* Drama Slow Quiet"
        added.own shouldBe listOf(Edit("Night", tracker))
        page(field.takeOut(given, added, "Night")) shouldBe "(Night*) Drama Slow Quiet"
        // Adding one that was taken out is bringing it back
        field.add(given, field.takeOut(given, none, "Slow"), listOf("slow")) shouldBe none
    }

    @Test
    fun `once cleared only the user's choice counts, for later ones too`() {
        val cleared = field.clear(given, field.add(given, none, listOf("Night")))
        page(cleared) shouldBe "(Night*) (Drama) (Slow) (Quiet)"
        val picked = field.bringBack(given, cleared, "Slow")
        page(picked) shouldBe "(Night*) (Drama) Slow (Quiet)"
        page(picked, given + "New") shouldBe "(Night*) (Drama) Slow (Quiet) (New)"
        // Gone at the source it is still the user's
        page(picked, listOf("Drama")) shouldBe "(Night*) Slow* (Drama)"
        page(field.takeOut(given, picked, "Slow")) shouldBe "(Night*) (Drama) (Slow) (Quiet)"
        field.shown(given, field.add(given, field.clear(given, none), listOf("A", "Drama"))) shouldBe
            listOf("A", "Drama")
    }

    @Test
    fun `a changed line is an own one, with the source's out under it`() {
        val changed = field.change(none, "Slow", "Slow life")
        page(changed) shouldBe "Slow life* Drama (Slow) Quiet"
        page(field.change(changed, "Slow life", "Calm")) shouldBe "Calm* Drama (Slow) Quiet"
        // Another spelling of the same word takes its place too
        val respelled = field.change(none, "Slow", "SLOW")
        page(respelled) shouldBe "SLOW* Drama (Slow) Quiet"
        page(field.bringBack(given, respelled, "Slow")) shouldBe "Drama Slow Quiet"
        field.change(none, "Slow", " ") shouldBe none
    }

    @Test
    fun `a link goes by its address, a fact by both its parts`() {
        val links = listOf(ExternalLink("Shop", "https://a.example"))
        val renamed = ListField.Links.change(ListEdit(), links[0], ExternalLink("Store", "https://a.example", "en"))
        ListField.Links.shown(links, renamed) shouldBe listOf(ExternalLink("Store", "https://a.example", "en"))
        ListField.Links.add(links, ListEdit(), listOf(ExternalLink("Half", ""))) shouldBe ListEdit()

        val facts = listOf(ExtraInfo("Year", "2019"))
        val out = ListField.Info.takeOut(facts, ListEdit(), facts[0])
        ListField.Info.shown(facts, out) shouldBe emptyList()
        ListField.Info.shown(listOf(ExtraInfo("Year", "2020")), out) shouldBe listOf(ExtraInfo("Year", "2020"))
    }
}
