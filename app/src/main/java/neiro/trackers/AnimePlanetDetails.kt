package neiro.trackers

import org.jsoup.nodes.Document
import tachiyomi.domain.manga.model.MangaStatus

/** From the page of the series, as the site has no API. [page] gives it, null when there is none. */
internal class AnimePlanetDetails(private val page: suspend (String) -> Document?) : DetailsSite {
    override suspend fun details(at: Place): Details? = page(at.url)?.let(::read)

    private fun read(page: Document): Details {
        val title = page.selectFirst("h1[itemprop=name]")?.text()
        val tags = page.select(".tags a[href^=/manga/tags/]").map { it.text() }.distinct()
        val origin = Origin.entries.find { kind -> tags.any { it.equals(kind.name, ignoreCase = true) } }
            // It marks those that aren't manga
            ?: if ("OEL" in tags) null else Origin.MANGA.takeIf { tags.isNotEmpty() }
        val credits = Credits(
            page.select(".EntryPage__content__section__staff .CharacterCard").map {
                it.selectFirst(".CharacterCard__title")?.text() to it.selectFirst(".CharacterCard__body")?.text()
            },
        )
        // "2018 - 2023", "1989 - ?"
        val years = page.selectFirst(".entryBar .iconYear")?.text().orEmpty()
        val score = page.selectFirst(".entryBar .avgRating")?.attr("title")?.substringBefore(" out of 5")
        return Details(
            title = title,
            names = namesBeside(
                title,
                page.selectFirst("h2.aka")?.text().orEmpty().substringAfter(':').split(", ").map { nameOf(it) },
            ),
            authors = credits.authors,
            artists = credits.artists,
            description = SiteText.plain(page.selectFirst(".synopsisManga")?.html()),
            tags = tags,
            status = when {
                years.endsWith("?") -> MangaStatus.Ongoing
                " - " in years -> MangaStatus.Completed
                else -> null
            },
            cover = page.selectFirst("meta[property=og:image]")?.attr("content"),
            originalLanguage = origin?.language,
            rating = ratingOf(score?.toDoubleOrNull()?.times(20)),
            year = yearOf(years),
            facts = magazines(page.select(".entryBar a[href^=/manga/magazines/]").map { it.text() }) +
                page.select(".entryBar a[href^=/manga/publishers/]").map { Fact(Fact.Kind.PUBLISHER, it.text()) },
        )
    }
}
