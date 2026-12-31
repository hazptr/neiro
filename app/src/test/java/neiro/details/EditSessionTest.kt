package neiro.details

import io.kotest.matchers.shouldBe
import neiro.details.EditSession.Companion.with
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.ExternalLink
import tachiyomi.domain.manga.model.MangaCover
import tachiyomi.domain.manga.model.MangaRating
import tachiyomi.domain.manga.model.MangaStats
import tachiyomi.domain.manga.model.MangaStatus
import java.io.File

class EditSessionTest {

    private val given = SeriesDetails(
        title = "Lantern Road",
        author = "A. Writer",
        genre = listOf("Drama", "Slow"),
        status = MangaStatus.Ongoing,
        externalLinks = listOf(ExternalLink("Site", "https://a.test/1", "en")),
        rating = MangaRating(80, 12),
        stats = MangaStats(views = 48_302, likes = 0),
    )

    private fun draft(id: Long, given: SeriesDetails = this.given) =
        SeriesDraft(EditedSeries(given, SeriesEdits.NONE), MangaCover(id, 1, true, null, null))

    private fun session(vararg ids: Long) =
        ids.fold(EditSession(ids.toList())) { session, id -> session.loaded(id, draft(id)) }

    private fun EditSession.type(field: TypedField, vararg letters: String) =
        letters.fold(this) { session, text -> session.typed(field) { field.set(it, text) } }

    private val EditSession.now get() = draft!!.series

    @Test
    fun `each letter counts, and a visit to a field is one step`() {
        val typed = session(1).type(TypedField.AUTHOR, "B", "B.", "B. Other")
        TypedField.AUTHOR.shown(typed.now) shouldBe "B. Other"

        val left = typed.left().type(TypedField.TITLE, "Lamp", "Lamp Road").left()
        val once = left.undone()
        TypedField.TITLE.shown(once.now) shouldBe "Lantern Road"
        TypedField.AUTHOR.shown(once.now) shouldBe "B. Other"
        once.undone().now.edits shouldBe SeriesEdits.NONE
        once.undone().canUndo shouldBe false
    }

    @Test
    fun `a field written in without a visit leaves the one before`() {
        val both = session(1).type(TypedField.AUTHOR, "Me").type(TypedField.TITLE, "Lamp", "Lamp Road")
        TypedField.AUTHOR.shown(both.now) shouldBe "Me"
        TypedField.TITLE.shown(both.now) shouldBe "Lamp Road"
        val once = both.undone()
        TypedField.AUTHOR.shown(once.now) shouldBe "Me"
        once.undone().now.edits shouldBe SeriesEdits.NONE
    }

    @Test
    fun `a letter after Next, Undo or Reset all, before they are drawn, is left out`() {
        val typing = session(1, 2).type(TypedField.AUTHOR, "Me")
        fun EditSession.late() = typed(TypedField.AUTHOR, typing.revision) { TypedField.AUTHOR.set(it, "Mex") }
        for (after in listOf(typing.next(), typing.undone(), typing.reset())) {
            after.late() shouldBe after
            TypedField.AUTHOR.shown(after.type(TypedField.AUTHOR, "You").now) shouldBe "You"
        }
        // Another field was only left
        TypedField.AUTHOR.shown(typing.left().late().now) shouldBe "Mex"
    }

    @Test
    fun `Undo while typing takes back what is typed`() {
        val undone = session(1).type(TypedField.TITLE, "La").undone()
        undone.now.edits shouldBe SeriesEdits.NONE
        undone.isTyping shouldBe false
    }

    @Test
    fun `a visit that changes nothing is no step`() {
        session(1).type(TypedField.AUTHOR, "A", "A. Writer").left().canUndo shouldBe false
        session(1).done { OneField.Status.set(it, MangaStatus.Ongoing) }.canUndo shouldBe false
    }

    @Test
    fun `a value taken stands in the place of what was being typed`() {
        val first = session(1).type(TypedField.AUTHOR, "Mine").left()
        val picked = first.type(TypedField.AUTHOR, "Min").picked { TypedField.AUTHOR.set(it, "A. Writer") }
        picked.now.edits shouldBe SeriesEdits.NONE
        TypedField.AUTHOR.shown(picked.undone().now) shouldBe "Mine"
    }

    @Test
    fun `an empty title is the source's, an empty author is none`() {
        session(1).type(TypedField.TITLE, "").now.edits shouldBe SeriesEdits.NONE
        TypedField.AUTHOR.shown(session(1).type(TypedField.AUTHOR, " ").now) shouldBe ""
    }

    @Test
    fun `Next leaves what is typed behind, and Undo goes back to its series`() {
        val run = session(1, 2, 3).type(TypedField.TITLE, "One").next().type(TypedField.TITLE, "Two").next()
        run.id shouldBe 3
        run.isLast shouldBe true
        run.next().id shouldBe 3

        val back = run.undone()
        back.id shouldBe 2
        back.now.edits shouldBe SeriesEdits.NONE
        TypedField.TITLE.shown(back.drafts.getValue(1).series) shouldBe "One"
        back.undone().id shouldBe 1
    }

    @Test
    fun `a picture that comes late is a step of its series, and what is typed goes on`() {
        val cover = OwnCover(File("cover"))
        val late = session(1, 2).next().type(TypedField.TITLE, "Tw").stepped(1) { it.copy(cover = cover) }
        late.id shouldBe 2
        late.type(TypedField.TITLE, "Two").left().undone().let {
            it.drafts.getValue(2).series.edits shouldBe SeriesEdits.NONE
            it.undone().drafts.getValue(1).cover shouldBe null
        }

        val same = session(1).type(TypedField.TITLE, "On")
            .stepped(1) { it.with(OneField.Banner.set(it.series, "https://b.test/2")) }
            .type(TypedField.TITLE, "One").left()
        same.now.edits.title?.value shouldBe "One"
        same.undone().now.edits shouldBe SeriesEdits(banner = Edit("https://b.test/2"))
        same.undone().undone().now.edits shouldBe SeriesEdits.NONE
    }

    @Test
    fun `Reset all is one step, with the cover`() {
        val edited = session(1).type(TypedField.TITLE, "One").left().stepped(1) {
            it.copy(cover = OwnCover(File("cover")))
        }
        val reset = edited.reset()
        reset.isEdited shouldBe false
        reset.undone().draft shouldBe edited.draft
    }

    @Test
    fun `the source's news come in under what is edited`() {
        val news = session(
            1,
        ).type(TypedField.VIEWS, "5").given(1, given.copy(author = "C", stats = MangaStats(views = 9)))
        TypedField.AUTHOR.shown(news.now) shouldBe "C"
        TypedField.VIEWS.shown(news.now) shouldBe "5"
        TypedField.VIEWS.given(news.now) shouldBe "9"
    }

    @Test
    fun `numbers are digits up to their most, and none is no edit of 0`() {
        TypedField.RATING.typed("0950") shouldBe "100"
        TypedField.VIEWS.typed("48,302") shouldBe "48302"
        TypedField.VIEWS.typed("٤٨") shouldBe "48"
        TypedField.VOTES.typed("99999999999999999999999") shouldBe "${Int.MAX_VALUE}"
        TypedField.VIEWS.typed("000") shouldBe ""
        session(1).type(TypedField.LIKES, "").now.edits shouldBe SeriesEdits.NONE
        session(1).type(TypedField.RATING, "9", "95").now.edits shouldBe SeriesEdits(score = Edit(95))
        TypedField.RATING.shown(session(1).type(TypedField.RATING, "").now) shouldBe ""
    }

    @Test
    fun `tags are typed between commas, as they are known to be written`() {
        tagsIn("drama, sea ,,New One", listOf("Drama", "Sea")) shouldBe listOf("Drama", "Sea", "New One")
        tagsLike("s", listOf("Classic", "Sea", "Slow", "Mystery"), on = listOf("slow")) shouldBe
            listOf("s", "Sea", "Classic", "Mystery")
        tagsLike("sea", listOf("Classic", "Sea", "Research"), on = emptyList()) shouldBe listOf("Sea", "Research")

        val typed = session(1).typed(ManyField.Tags) { ManyField.Tags.add(it, listOf("Se")) }
            .typed(ManyField.Tags) { ManyField.Tags.add(it, listOf("Sea")) }
        ManyField.Tags.shown(typed.now) shouldBe listOf("Sea", "Drama", "Slow")
        ManyField.Tags.shown(typed.settled!!) shouldBe listOf("Drama", "Slow")
    }

    @Test
    fun `a line is written in parts, and emptied it is out`() {
        val links = ManyField.Links
        val series = session(1).now
        val site = given.externalLinks.single()
        links.bad(listOf("Mine", "")) shouldBe 1
        links.bad(listOf("Mine", "nowhere")) shouldBe 1
        links.bad(listOf("", "a.test")) shouldBe 0
        links.bad(listOf("", "")) shouldBe null
        links.bad(listOf("Mine", "b.test/x")) shouldBe null

        val added = session(1).typed(links) { links.write(it, null, listOf("Mine", "b.test/x")) }
        links.shown(added.now) shouldBe listOf(ExternalLink("Mine", "https://b.test/x"), site)
        val changed = session(1).typed(links) { links.write(it, site, listOf("Site", "https://a.test/2")) }
        links.shown(changed.now) shouldBe listOf(site.copy(url = "https://a.test/2"))
        links.lines(changed.now).map { it.isOn } shouldBe listOf(true, false)
        links.shown(series.copy(edits = links.write(series, site, listOf(" ", "")))) shouldBe emptyList()
        links.write(series, null, listOf("Mine", "")) shouldBe SeriesEdits.NONE
    }

    @Test
    fun `a filled blank list and the page behind say whose they are`() {
        val anilist = Origin.tracker(2)
        val blank = EditedSeries(SeriesDetails("A"), SeriesEdits.NONE)
        val filled = blank.copy(edits = ManyField.Tags.add(blank, listOf("Sea", "Slow"), anilist))
        ManyField.Tags.origin(filled) shouldBe anilist
        ManyField.Tags.origin(filled.copy(edits = ManyField.Tags.add(filled, listOf("Mine")))) shouldBe null
        moreEdits(filled) shouldBe emptyList()
        moreEdits(blank.copy(edits = OneField.Language.set(blank, "en", anilist))) shouldBe listOf(anilist)
    }
}
