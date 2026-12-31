package neiro.trackers

import tachiyomi.domain.manga.model.ContentRating
import tachiyomi.domain.manga.model.ExternalLink
import tachiyomi.domain.manga.model.MangaStatus

/** The user's own server at [url], asked through its source, which has the login. */
internal class KomgaDetails(private val url: String, private val http: SiteHttp) : DetailsSite {
    override suspend fun details(at: Place): Details? {
        // The server may have moved since
        val address = "$url/api/" + at.url.substringAfterLast("/api/")
        val series = http.get(address) ?: return null
        // A reading list has no more than a name and a summary
        val meta = series.part("metadata") ?: series
        val books = series.part("booksMetadata")
        val title = meta.text("title") ?: meta.text("name")
        val credits = Credits(books?.parts("authors").orEmpty().map { it.text("name") to it.text("role") })
        return Details(
            title = title,
            names = namesBeside(title, meta.parts("alternateTitles").map { nameOf(it.text("title")) }),
            authors = credits.authors,
            artists = credits.artists,
            // Without one of its own, its first book's
            description = SiteText.plain(meta.text("summary") ?: books?.text("summary")),
            tags = (meta.texts("genres") + meta.texts("tags") + books?.texts("tags").orEmpty()).distinct(),
            // It says ongoing until someone says otherwise
            status = statusOf(meta.text("status"))
                .takeIf { it != MangaStatus.Ongoing || meta.text("statusLock") == "true" },
            cover = "$address/thumbnail",
            contentRating = when (meta.number("ageRating")?.toInt()) {
                null -> null
                in 0..12 -> ContentRating.Everyone
                in 13..15 -> ContentRating.Teen
                in 16..17 -> ContentRating.Mature
                else -> ContentRating.Adults
            },
            year = yearOf(books?.text("releaseDate")),
            links = meta.parts("links").mapNotNull { link ->
                link.text("url")?.let { ExternalLink(link.text("label") ?: it, it) }
            },
            facts = listOfNotNull(meta.text("publisher")?.let { Fact(Fact.Kind.PUBLISHER, it) }),
        )
    }
}

/** The user's own server. Its covers need the user's key in their address, so there is none. */
internal class KavitaDetails(private val http: SiteHttp) : DetailsSite {
    override suspend fun details(at: Place): Details? {
        val series = http.get(at.url) ?: return null
        val server = at.url.substringBefore("/api/")
        val meta = http.get("$server/api/Series/metadata?seriesId=${at.url.substringAfterLast('/')}") ?: return null
        fun people(key: String) = meta.parts(key).mapNotNull { it.text("name") }.distinct()
        val title = series.text("name")
        return Details(
            title = title,
            names = namesBeside(title, listOf(nameOf(series.text("localizedName")))),
            authors = people("writers"),
            artists = people("pencillers"),
            description = SiteText.plain(meta.text("summary")),
            tags = (meta.parts("genres") + meta.parts("tags")).mapNotNull { it.text("title") }.distinct(),
            // It says ongoing until a file says how many there are, or the user which it is
            status = meta.number("publicationStatus")?.let { STATES.getOrNull(it.toInt()) }?.takeIf {
                it != MangaStatus.Ongoing || meta.text("publicationStatusLocked") == "true" ||
                    (meta.number("totalCount") ?: 0.0) > 0
            },
            contentRating = when (meta.number("ageRating")?.toInt()) {
                // Early childhood, everyone, G, 10 and up, kids to adults
                2, 3, 4, 5, 7 -> ContentRating.Everyone

                // PG, teen
                6, 8 -> ContentRating.Teen

                // 15 and up, 17 and up, mature
                9, 10, 11 -> ContentRating.Mature

                // 18 and up, adults only, X
                12, 13, 14 -> ContentRating.Adults

                else -> null
            },
            year = meta.number("releaseYear")?.toInt()?.takeIf { it > 0 },
            links = meta.text("webLinks").orEmpty().split(',').filter { it.startsWith("http") }
                .map { ExternalLink(it, it) },
            facts = people("publishers").map { Fact(Fact.Kind.PUBLISHER, it) },
        )
    }

    private companion object {
        /** Its 0 to 4. At the last it has ended, but not all of it is there. */
        val STATES = listOf(
            MangaStatus.Ongoing,
            MangaStatus.OnHiatus,
            MangaStatus.Completed,
            MangaStatus.Cancelled,
            MangaStatus.PublishingFinished,
        )
    }
}
