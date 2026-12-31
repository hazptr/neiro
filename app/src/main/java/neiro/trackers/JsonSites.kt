package neiro.trackers

import neiro.track.MangaBakaCatalog
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import tachiyomi.domain.manga.model.ContentRating
import tachiyomi.domain.manga.model.ExternalLink
import tachiyomi.domain.manga.model.MangaStatus

/** What an app may ask without a login, by its client id. */
internal class MyAnimeListDetails(private val http: SiteHttp) : DetailsSite {
    override suspend fun details(at: Place): Details? {
        val manga = http.get("https://api.myanimelist.net/v2/manga/${at.remoteId}?fields=$FIELDS") ?: return null
        val title = manga.text("title")
        val names = manga.part("alternative_titles")
        val origin = Origin.of(manga.text("media_type"))
        val genres = manga.parts("genres").mapNotNull { it.text("name") }
        val credits = Credits(
            manga.parts("authors").map { author ->
                val person = author.part("node")
                listOfNotNull(person?.text("first_name"), person?.text("last_name")).joinToString(" ") to
                    author.text("role")
            },
        )
        return Details(
            title = title,
            names = namesBeside(
                title,
                // Korean and Chinese ones are "ja" too
                listOf(nameOf(names?.text("en"), "en"), nameOf(names?.text("ja"), origin?.language)) +
                    names?.texts("synonyms").orEmpty().map { nameOf(it) },
            ),
            authors = credits.authors,
            artists = credits.artists,
            description = SiteText.plain(manga.text("synopsis")),
            tags = genres,
            status = statusOf(manga.text("status")),
            cover = manga.part("main_picture")?.text("large"),
            originalLanguage = origin?.language,
            contentRating = if (manga.text("nsfw") == "black") ContentRating.Adults else ageOf(genres),
            rating = ratingOf(manga.number("mean")?.times(10)),
            year = yearOf(manga.text("start_date")),
            facts = magazines(manga.parts("serialization").map { it.part("node")?.text("name") }),
        )
    }

    private companion object {
        const val FIELDS = "id,title,main_picture,alternative_titles,start_date,synopsis,mean,nsfw," +
            "genres,media_type,status,authors{first_name,last_name},serialization{name}"
    }
}

internal class MangaUpdatesDetails(private val http: SiteHttp) : DetailsSite {
    override suspend fun details(at: Place): Details? {
        val series = http.get("https://api.mangaupdates.com/v1/series/${at.remoteId}") ?: return null
        val title = series.text("title")
        val origin = Origin.of(series.text("type"))
        val genres = series.parts("genres").mapNotNull { it.text("genre") }
        val credits = Credits(series.parts("authors").map { it.text("name") to it.text("type") })
        return Details(
            title = title,
            names = namesBeside(title, series.parts("associated").mapNotNull { it.text("title")?.let(::named) }),
            authors = credits.authors,
            artists = credits.artists,
            description = SiteText.plain(series.text("description")),
            tags = (genres + voted(series.parts("categories").associate { it.text("category") to it.number("votes") }))
                .distinct(),
            // "completed" there is about its scanlation
            status = statusOf(series.text("status")?.let(STATE::find)?.groupValues?.get(1)),
            cover = series.part("image")?.part("url")?.text("original"),
            originalLanguage = origin?.language ?: languageNamed(series.text("type")),
            contentRating = when {
                "Adult" in genres || "Hentai" in genres -> ContentRating.Adults
                "Mature" in genres -> ContentRating.Mature
                else -> null
            },
            rating = ratingOf(series.number("bayesian_rating")?.times(10)),
            year = yearOf(series.text("year")),
            facts = publishers(series.parts("publishers").map { it.text("publisher_name") to it.text("type") }) +
                magazines(series.parts("publications").map { it.text("publication_name") }),
        )
    }

    /** "Attache-Moi (French)". */
    private fun named(title: String): Name {
        val language = languageNamed(title.substringAfterLast('(').removeSuffix(")"))
        return if (language == null) Name(title) else Name(title.substringBeforeLast('('), language)
    }

    /** Anyone may add one, so those that most who voted agree on. */
    private fun voted(categories: Map<String?, Double?>): List<String> {
        val votes = categories.mapValues { it.value ?: 0.0 }
        val least = maxOf(LEAST_VOTES, (votes.values.maxOrNull() ?: 0.0) / 2)
        return votes.filterValues { it >= least }.entries.sortedByDescending { it.value }
            // "Dungeon/s", "Celebrity/ies"
            .mapNotNull { it.key?.replace(PLURAL, "") }
    }

    private companion object {
        /** The first is the original's: "27 Volumes (Hiatus)", then "9 Volumes (Bunkoban - Ongoing)". */
        val STATE = Regex("""\((Ongoing|Complete|Hiatus|Cancelled|Discontinued)\b""")
        val PLURAL = Regex("""/(?:s|es|ies)\b""")
        const val LEAST_VOTES = 10.0
    }
}

/** Ukrainian where it has it. */
internal class HikkaDetails(private val http: SiteHttp) : DetailsSite {
    override suspend fun details(at: Place): Details? {
        val slug = at.url.toHttpUrlOrNull()?.pathSegments?.lastOrNull { it.isNotEmpty() } ?: return null
        val manga = http.get("https://api.hikka.io/manga/$slug") ?: return null
        val title = manga.text("title_ua") ?: manga.text("title_en") ?: manga.text("title_original")
        val origin = Origin.of(manga.text("media_type"))
        val genres = manga.parts("genres")
        val credits = Credits(
            manga.parts("authors").map { author ->
                val person = author.part("person")
                (person?.text("name_ua") ?: person?.text("name_en") ?: person?.text("name_native")) to
                    author.parts("roles").mapNotNull { it.text("name_en") }.joinToString()
            },
        )
        return Details(
            title = title,
            names = namesBeside(
                title,
                listOf(
                    nameOf(manga.text("title_en"), "en"),
                    nameOf(manga.text("title_native"), origin?.language),
                    nameOf(manga.text("title_original")),
                ) + manga.texts("synonyms").map { nameOf(it) },
            ),
            authors = credits.authors,
            artists = credits.artists,
            description = SiteText.plain(manga.text("synopsis_ua")) ?: SiteText.plain(manga.text("synopsis_en")),
            tags = genres.mapNotNull { it.text("name_ua") ?: it.text("name_en") }.distinct(),
            status = statusOf(manga.text("status")),
            cover = manga.text("image"),
            originalLanguage = origin?.language,
            contentRating = ageOf(genres.map { it.text("name_en") }),
            rating = ratingOf(manga.number("score")?.times(10)),
            year = manga.number("year")?.toInt(),
            // "read" leads to scanlations
            links = manga.parts("external").filter { it.text("type") == "general" }.mapNotNull { link ->
                link.text("url")?.let { ExternalLink(link.text("text") ?: it, it) }
            },
            facts = magazines(manga.parts("magazines").map { it.text("name_en") }),
        )
    }
}

/** Asked as the rest of its catalog, never with the user's login. */
internal class MangaBakaDetails(private val catalog: MangaBakaCatalog) : DetailsSite {
    override suspend fun details(at: Place): Details? {
        val asked = catalog.details("${at.remoteId}")
        // A double goes on as the entry it was merged into
        val series = asked?.text("merged_with")?.let { catalog.details(it) } ?: asked ?: return null
        val title = series.text("title")
        val language = tag(series.text("original_language"))
        val tags = series.parts("tags_v2").filter { it.text("is_spoiler") != "true" }
        return Details(
            title = title,
            names = namesBeside(
                title,
                listOf(nameOf(series.text("native_title"), language), nameOf(series.text("romanized_title"))) +
                    series.parts("titles").map { nameOf(it.text("title"), tag(it.text("language"))) },
            ),
            authors = series.texts("authors"),
            artists = series.texts("artists"),
            description = SiteText.plain(series.text("description")),
            tags = (tags.filter { it.text("is_genre") == "true" } + tags.filter { it.text("weight") == "core" })
                .mapNotNull { it.text("name") }.distinct(),
            status = statusOf(series.text("status")),
            cover = series.part("cover")?.part("raw")?.text("url"),
            originalLanguage = language,
            // "safe" is only about sex
            contentRating = when (series.text("content_rating")) {
                "suggestive" -> ContentRating.Teen
                "erotica" -> ContentRating.Mature
                "pornographic" -> ContentRating.Adults
                else -> null
            },
            rating = ratingOf(series.number("rating")),
            year = series.number("year")?.toInt(),
            links = series.parts("links_v2").mapNotNull { link ->
                link.text("url")?.let { ExternalLink(link.text("name_display") ?: it, it, tag(link.text("language"))) }
            },
            facts = publishers(series.parts("publishers").map { it.text("name") to it.text("type") }),
        )
    }

    private fun tag(language: String?): String? = when (language) {
        "unknown" -> null
        "es-la" -> "es-419"
        else -> language
    }
}

/** From its own description: it answers only with a login. [id] is its form of ours. */
internal class ComickDetails(private val http: SiteHttp, private val id: (Long) -> String) : DetailsSite {
    override suspend fun details(at: Place): Details? {
        val series = http.get("https://api.comick.dev/integrations/v1/titles/${id(at.remoteId)}")?.part("data")
            ?: return null
        val title = series.text("title")
        val origin = Origin.ofCountry(series.text("country"))
        return Details(
            title = title,
            names = namesBeside(title, series.parts("titles").map { nameOf(it.text("title"), it.text("lang")) }),
            description = SiteText.plain(series.text("description")),
            status = series.number("status")?.let { STATES.getOrNull(it.toInt() - 1) },
            cover = series.text("cover_url"),
            originalLanguage = origin?.language,
            rating = ratingOf(series.number("bayesian_rating")?.times(10)),
            year = series.number("year")?.toInt(),
        )
    }

    private companion object {
        /** Its 1 to 5. */
        val STATES = listOf(
            MangaStatus.Ongoing,
            MangaStatus.Completed,
            MangaStatus.Cancelled,
            MangaStatus.OnHiatus,
            MangaStatus.Upcoming,
        )
    }
}
