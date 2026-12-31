package neiro.trackers

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.MangaStatus

class AnimePlanetDetailsTest {

    /** The parts of the site's page that are read, about a series in the public domain. */
    private fun page(years: String, vararg tags: String) = """
        <meta property='og:image' content='https://a/primary/5.jpg?t=1' />
        <h1 itemprop="name" >Meongteongguri</h1>
        <h2 class="aka"> Alt titles: The Fool, 멍텅구리 </h2>
        <section class="pure-g entryBar">
          <div class="pure-1 md-1-5"> Ch: 200 </div>
          <div class="pure-1 md-1-5"> <a href="/manga/magazines/chosun-ilbo">Chosun Ilbo</a> </div>
          <div class="pure-1 md-1-5"> <span class='iconYear'> $years </span> </div>
          <div class="pure-1 md-1-5"><div class="avgRating" title="4.608 out of 5 from 34,748 votes"></div></div>
        </section>
        <div class="synopsisManga"><p>Choi goes courting.</p></div> <div class="notes"><p>Source: A paper</p></div>
        <div class="tags "><h4>Tags</h4><ul>
          ${tags.joinToString("") { """<li> <a href="/manga/tags/$it"> $it </a> </li>""" }}
        </ul></div>
        <section class="EntryPage__content__section EntryPage__content__section__staff castaff">
          <a class="CharacterCard" href="/people/1"><strong class="CharacterCard__title">Noh Soo-hyun</strong>
            <div class="CharacterCard__body">Artist</div></a>
          <a class="CharacterCard" href="/people/2"><strong class="CharacterCard__title">Lee Sang-hyup</strong>
            <div class="CharacterCard__body">Author</div></a>
        </section>
    """

    private suspend fun read(page: String) =
        AnimePlanetDetails { Jsoup.parse(page, "https://www.anime-planet.com") }.details(at(5, "https://a/5"))

    @Test
    fun `the page of a series`() = runBlocking<Unit> {
        read(page("1924 - 1927", "Comedy", "Manhwa")) shouldBe Details(
            title = "Meongteongguri",
            names = listOf(Name("The Fool"), Name("멍텅구리")),
            authors = listOf("Lee Sang-hyup"),
            artists = listOf("Noh Soo-hyun"),
            description = "Choi goes courting.",
            tags = listOf("Comedy", "Manhwa"),
            status = MangaStatus.Completed,
            cover = "https://a/primary/5.jpg?t=1",
            originalLanguage = "ko",
            rating = 92,
            year = 1924,
            facts = listOf(Fact(Fact.Kind.MAGAZINE, "Chosun Ilbo")),
        )
    }

    @Test
    fun `one that goes on, one it doesn't say it of, one that isn't there`() = runBlocking<Unit> {
        read(page("1924 - ?", "Comedy"))?.run { status to originalLanguage } shouldBe (MangaStatus.Ongoing to "ja")
        read(page("1924", "OEL"))?.run { status to originalLanguage } shouldBe (null to null)
        AnimePlanetDetails { null }.details(at(6)) shouldBe null
    }
}
