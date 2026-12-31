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
    fun `what is missing leaves out what was taken out, unless all was cleared`() {
        val theirs = listOf("drama", "Night", " night ", "", "Slow")
        field.missing(given, none, theirs) shouldBe listOf("Night")
        field.missing(given, field.takeOut(given, none, "Slow"), theirs) shouldBe listOf("Night")
        field.missing(given, field.clear(given, none), theirs) shouldBe listOf("drama", "Night", "Slow")
        // The source's fact, taken out by its name, isn't offered with another value
        val info = ListField.Info
        val year = listOf(ExtraInfo("Year", "1904"))
        info.missing(year, info.takeOut(year, ListEdit(), year[0]), listOf(ExtraInfo("Year", "1905"))) shouldBe
            emptyList()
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
    fun `a link goes by its address`() {
        val links = listOf(ExternalLink("Shop", "https://a.example"))
        val renamed = ListField.Links.change(ListEdit(), links[0], ExternalLink("Store", "https://a.example", "en"))
        ListField.Links.shown(links, renamed) shouldBe listOf(ExternalLink("Store", "https://a.example", "en"))
        ListField.Links.add(links, ListEdit(), listOf(ExternalLink("Half", ""))) shouldBe ListEdit()
    }

    private val info = ListField.Info
    private fun facts(vararg values: String) = values.map { ExtraInfo("Chapters", it) }
    private fun shown(edit: ListEdit<ExtraInfo>, vararg given: String) =
        info.shown(facts(*given), edit).map { it.value }

    @Test
    fun `a fact taken out stays out when the source counts on`() {
        val out = info.takeOut(facts("120"), ListEdit(), facts("120").single())
        shown(out, "120") shouldBe emptyList()
        shown(out, "121") shouldBe emptyList()
        info.shown(listOf(ExtraInfo("Year", "2019")), out).size shouldBe 1
        info.against(facts("121"), out) shouldBe out
        val later = facts("121")
        info.bringBack(later, out, later.single()) shouldBe ListEdit()
        info.add(later, out, later) shouldBe ListEdit()
        // An own one beside it counts
        shown(info.add(later, out, facts("9")), "122") shouldBe listOf("9")
    }

    @Test
    fun `of several facts of one name only the one meant is taken out`() {
        val given = facts("1", "2")
        val out = info.takeOut(given, ListEdit(), given[0])
        shown(out, "1", "2") shouldBe listOf("2")
        shown(out, "3", "2") shouldBe listOf("3", "2")
        // Taken out while it was the only one: all are, and come back one by one
        val name = info.takeOut(facts("1"), ListEdit(), given[0])
        shown(name, "1", "2") shouldBe emptyList()
        shown(info.bringBack(given, name, given[0]), "1", "2") shouldBe listOf("1")
    }

    @Test
    fun `a changed fact stays in the place of the source's until that says the same`() {
        for (to in listOf(ExtraInfo("Chapters", "130"), ExtraInfo("CHAPTERS", "120"))) {
            val edit = info.against(facts("120"), info.change(ListEdit(), facts("120").single(), to))
            info.shown(facts("120"), edit) shouldBe listOf(to)
            info.shown(facts("121"), edit) shouldBe listOf(to)
            info.shown(listOf(to), edit) shouldBe listOf(to)
            info.against(listOf(to), edit) shouldBe ListEdit()
            info.shown(listOf(to), info.takeOut(listOf(to), edit, to)) shouldBe emptyList()
        }
    }
}
