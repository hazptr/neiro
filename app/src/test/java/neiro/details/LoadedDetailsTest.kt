package neiro.details

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.ExternalLink
import tachiyomi.domain.manga.model.ExtraInfo
import tachiyomi.domain.manga.model.MangaCover
import tachiyomi.domain.manga.model.MangaRating
import tachiyomi.domain.manga.model.MangaStatus
import java.io.File

/** What becomes of a series' details with those of trackers. */
class LoadedDetailsTest {

    private val anilist = Reply.Told(
        2,
        SeriesDetails(
            title = "Lantern Road",
            author = "A. Writer",
            artist = "B. Drawer",
            description = "A road.",
            genre = listOf("Drama", "Night"),
            altTitles = listOf("Rue des lanternes", "Lantern Road"),
            externalLinks = listOf(ExternalLink("Site", "https://a.test/1")),
            extraInfo = listOf(ExtraInfo("Year", "1904")),
            rating = MangaRating(80, null),
        ),
    )
    private val kitsu = Reply.Told(
        3,
        SeriesDetails(
            title = "Lantern Rd.",
            author = "A. Writer",
            description = "Another road.",
            status = MangaStatus.Completed,
            genre = listOf("drama", "Slow"),
        ),
    )

    private fun session(given: SeriesDetails) = EditSession(listOf(1)).loaded(
        1,
        SeriesDraft(EditedSeries(given, SeriesEdits.NONE), MangaCover(1, 1, true, "https://a.test/cover", null)),
    )

    private fun EditSession.told(vararg told: Reply.Told) =
        about(1) { it.copy(load = DetailsLoad(told.associateBy { one -> one.who })) }

    private val EditSession.now get() = draft!!.series

    @Test
    fun `blanks take the first who has them, and all else stays`() {
        val bare = session(SeriesDetails(title = "Lanterns", author = "Someone"))
        val filled = bare.filled(1, listOf(anilist, kitsu))

        TypedField.TITLE.shown(filled.now) shouldBe "Lanterns"
        TypedField.AUTHOR.shown(filled.now) shouldBe "Someone"
        filled.now.edits.artist shouldBe Edit("B. Drawer", anilist.origin)
        filled.now.edits.description shouldBe Edit("A road.", anilist.origin)
        filled.now.edits.status shouldBe Edit(MangaStatus.Completed, kitsu.origin)
        filled.undone().now.edits shouldBe SeriesEdits.NONE
        filled.undone().canUndo shouldBe false
    }

    @Test
    fun `a list takes one tracker's, and only while nothing is in it`() {
        val filled = session(SeriesDetails(title = "Lanterns", altTitles = listOf("Lamps")))
            .filled(1, listOf(anilist, kitsu))
        ManyField.Tags.shown(filled.now) shouldContainExactly listOf("Drama", "Night")
        ManyField.Tags.origin(filled.now) shouldBe anilist.origin
        ManyField.Titles.shown(filled.now) shouldContainExactly listOf("Lamps")
    }

    @Test
    fun `numbers are never filled, nor by Take all, but offered`() {
        val all = session(SeriesDetails(title = "Lanterns")).told(anilist).filled(1, listOf(anilist), isAll = true)
        TypedField.RATING.shown(all.now) shouldBe ""
        TypedField.RATING.field.voices(all.draft!!).map { it.value } shouldContainExactly listOf("80")
    }

    @Test
    fun `what the user emptied or is typing isn't blank`() {
        val emptied = session(SeriesDetails(title = "Lanterns", author = "Someone", genre = listOf("Hot")))
            .done { TypedField.AUTHOR.set(it, "") }
            .done(ManyField.Tags::clear)
            .filled(1, listOf(anilist))
        TypedField.AUTHOR.shown(emptied.now) shouldBe ""
        ManyField.Tags.shown(emptied.now).shouldBeEmpty()

        val typing = session(SeriesDetails(title = "Lanterns")).typed(TypedField.AUTHOR) {
            TypedField.AUTHOR.set(it, "Me")
        }
            .filled(1, listOf(anilist))
        TypedField.AUTHOR.shown(typing.now) shouldBe "Me"
        TypedField.ARTIST.shown(typing.now) shouldBe "B. Drawer"
        typing.isTyping shouldBe true
        // The next letter doesn't take the filling back
        val typed = typing.typed(TypedField.AUTHOR) { TypedField.AUTHOR.set(it, "Me too") }.left()
        TypedField.ARTIST.shown(typed.now) shouldBe "B. Drawer"
        TypedField.AUTHOR.shown(typed.undone().now) shouldBe ""
        TypedField.ARTIST.shown(typed.undone().now) shouldBe "B. Drawer"
        typed.undone().undone().now.edits shouldBe SeriesEdits.NONE
    }

    @Test
    fun `Take all takes everything of one, adds to lists and is one step`() {
        val given = SeriesDetails(title = "Lanterns", author = "Someone", genre = listOf("Hot", "Night"))
        val before = session(given).told(anilist, kitsu)
        before.draft!!.hasMore(anilist) shouldBe true
        val all = before.filled(1, listOf(anilist), isAll = true)
        TypedField.TITLE.shown(all.now) shouldBe "Lantern Road"
        TypedField.AUTHOR.shown(all.now) shouldBe "A. Writer"
        ManyField.Tags.shown(all.now).toSet() shouldBe setOf("Hot", "Night", "Drama")
        ManyField.Titles.shown(all.now) shouldContainExactly listOf("Rue des lanternes")
        all.draft!!.hasMore(anilist) shouldBe false
        all.draft!!.hasMore(kitsu) shouldBe true
        all.undone().now.edits shouldBe SeriesEdits.NONE
    }

    @Test
    fun `loading again updates what carries the tracker's name, not what the user chose`() {
        val filled = session(SeriesDetails(title = "Lanterns")).filled(1, listOf(anilist))
            .done { TypedField.ARTIST.set(it, "Mine") }
        val later = anilist.copy(details = anilist.details.copy(author = "New", artist = "New"))
        val again = filled.filled(1, listOf(kitsu, later))
        TypedField.AUTHOR.shown(again.now) shouldBe "New"
        TypedField.ARTIST.shown(again.now) shouldBe "Mine"
    }

    @Test
    fun `the same value from several is offered once, the source first`() {
        val draft = session(SeriesDetails(title = "Lantern Rd.", author = "Someone")).told(anilist, kitsu).draft!!
        val authors = TypedField.AUTHOR.field.voices(draft)
        authors.map { it.value } shouldContainExactly listOf("Someone", "A. Writer")
        authors.map { it.who } shouldContainExactly listOf(listOf(null), listOf(anilist.origin, kitsu.origin))
        TypedField.TITLE.field.voices(draft).map { it.who } shouldContainExactly
            listOf(listOf(null, kitsu.origin), listOf(anilist.origin))
    }

    @Test
    fun `lists offer what they lack, each once, and all of it again after Clear`() {
        val tags = ManyField.Tags
        val loaded = session(SeriesDetails(title = "Lanterns", genre = listOf("Drama", "Hot"))).told(anilist, kitsu)
        fun EditSession.offered() = tags.offered(draft!!, now).map { (told, lines) -> told.who to lines }

        loaded.offered() shouldContainExactly listOf(2L to listOf("Night"), 3L to listOf("Slow"))
        val out = loaded.done { tags.toggle(it, tags.lines(it).first()) }
        out.offered() shouldContainExactly listOf(2L to listOf("Night"), 3L to listOf("Slow"))
        val cleared = loaded.done(tags::clear)
        cleared.offered() shouldContainExactly listOf(2L to listOf("Drama", "Night"), 3L to listOf("Slow"))
        val replaced = cleared.done { tags.add(it, listOf("Drama", "Night"), anilist.origin) }
        tags.shown(replaced.now).toSet() shouldBe setOf("Drama", "Night")
    }

    @Test
    fun `a cover joins the step it belongs to`() {
        val filled = session(SeriesDetails(title = "Lanterns")).filled(1, listOf(anilist))
        val picture = filled.want(1, PictureKind.COVER, isPicked = false, filled.lastStep)
        val cover = OwnCover(File("theirs"), anilist.origin)

        val joined = filled.wanting(picture).done { TypedField.AUTHOR.set(it, "Me") }.came(picture) { it.with(cover) }
        joined.draft!!.cover shouldBe cover
        joined.undone().draft!!.cover shouldBe cover
        joined.undone().undone().draft!!.cover shouldBe null
        joined.undone().undone().canUndo shouldBe false
    }

    @Test
    fun `covers keep their order whichever is shown`() {
        val from = PictureFrom.Kept(File("theirs"))
        val loaded = session(SeriesDetails(title = "Lanterns")).told(kitsu, anilist.copy(cover = from))
        loaded.draft!!.choices(PictureKind.COVER).map { it.isSource to it.isShown } shouldContainExactly
            listOf(true to true, false to false)

        val taken = loaded.stepped(1) { it.copy(cover = OwnCover(File("copy"), anilist.origin)) }.draft!!
        taken.choices(PictureKind.COVER).map { it.isSource to it.isShown } shouldContainExactly
            listOf(true to false, false to true)

        val own = loaded.stepped(1) { it.copy(cover = OwnCover(File("own"))) }.draft!!
        own.choices(PictureKind.COVER).map { it.origin to it.isShown } shouldContainExactly
            listOf(null to false, null to true, anilist.origin to false)
        loaded.draft!!.choices(PictureKind.BANNER).shouldBeEmpty()
    }

    @Test
    fun `a cover by its link is its tracker's after a restart too, unless that has another by now`() {
        val from = PictureFrom.Web("https://a.test/1.png".toHttpUrl())
        val loaded = session(SeriesDetails(title = "Lanterns")).told(anilist.copy(cover = from))
        fun shown(link: String) = loaded.stepped(1) { it.with(OwnCover(File("kept"), anilist.origin, link)) }.draft!!
            .choices(PictureKind.COVER).filter { it.isShown }.map { it.from }
        shown("https://a.test/1.png") shouldContainExactly listOf(from)
        shown("https://a.test/0.png") shouldContainExactly listOf(PictureFrom.Kept(File("kept")))
    }

    @Test
    fun `a cover still to come is given up with Reset, and waited for again with Undo`() {
        val waiting = SeriesEdits(cover = Edit("https://a.test/1.png"))
        val restored = session(SeriesDetails(title = "Lanterns")).stepped(1) {
            it.copy(series = it.series.copy(edits = waiting))
        }
        restored.isEdited shouldBe true
        for (reset in listOf(restored.reset(), restored.stepped(1) { it.withoutCover() })) {
            reset.isEdited shouldBe false
            reset.undone().now.edits shouldBe waiting
        }
    }
}
