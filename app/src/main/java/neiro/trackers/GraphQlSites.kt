package neiro.trackers

import com.apollographql.apollo.ApolloClient
import com.apollographql.apollo.api.Query
import com.apollographql.apollo.network.okHttpClient
import eu.kanade.tachiyomi.network.dataOrElse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import mihon.graphql.anilist.NeiroAniListDetailsQuery
import mihon.graphql.kitsu.NeiroKitsuDetailsQuery
import mihon.graphql.kitsu.type.AgeRatingEnum
import mihon.graphql.shikimori.NeiroShikimoriDetailsQuery
import mihon.graphql.shikimori.type.ExternalLinkKindEnum
import mihon.graphql.suwayomi.NeiroSuwayomiDetailsQuery
import neiro.network.FailedAnswers
import okhttp3.OkHttpClient
import tachiyomi.domain.manga.model.ContentRating
import tachiyomi.domain.manga.model.ExternalLink
import tachiyomi.domain.manga.model.MangaStatus
import java.io.IOException

/** Asks a site for GraphQL. */
internal class SiteGraphQl(url: String, client: OkHttpClient) {
    private val apollo = ApolloClient.Builder()
        .serverUrl(url)
        .okHttpClient(client)
        .dispatcher(Dispatchers.IO)
        // dataOrElse reads and closes it
        .httpExposeErrorBody(true)
        .build()

    suspend fun <D : Query.Data> ask(query: Query<D>): D = withContext(FailedAnswers.throwing) {
        apollo.query(query).execute().dataOrElse(query.name(), { throw IOException(query.name()) }) { it }
    }
}

internal class AniListDetails(client: OkHttpClient) : DetailsSite {
    private val site = SiteGraphQl("https://graphql.anilist.co", client)

    override suspend fun details(at: Place): Details? =
        site.ask(NeiroAniListDetailsQuery(at.remoteId.toInt())).Page?.media?.firstOrNull()?.let(::read)

    private fun read(media: NeiroAniListDetailsQuery.Medium): Details {
        val origin = Origin.ofCountry(media.countryOfOrigin)
        val title = media.title?.userPreferred
        val credits = Credits(
            media.staff?.edges.orEmpty().filterNotNull().map { it.node?.name?.userPreferred.orEmpty() to it.role },
        )
        val tags = media.tags.orEmpty().filterNotNull().filter {
            it.isGeneralSpoiler != true && it.isMediaSpoiler != true && (it.rank ?: 0) >= LEAST_RANK
        }.map { it.name }
        return Details(
            title = title,
            names = namesBeside(
                title,
                listOf(
                    nameOf(media.title?.english, "en"),
                    nameOf(media.title?.native, origin?.language),
                    nameOf(media.title?.romaji, origin?.let { "${it.language}-Latn" }),
                ) + media.synonyms.orEmpty().map { nameOf(it) },
            ),
            authors = credits.authors,
            artists = credits.artists,
            description = SiteText.plain(media.description),
            tags = (media.genres.orEmpty().filterNotNull() + tags).distinct(),
            status = statusOf(media.status?.rawValue),
            cover = media.coverImage?.extraLarge,
            banner = media.bannerImage,
            originalLanguage = origin?.language,
            contentRating = ContentRating.Adults.takeIf { media.isAdult == true },
            rating = ratingOf(media.averageScore?.toDouble()),
            year = media.startDate?.year,
            links = media.externalLinks.orEmpty().filterNotNull().filter { it.isDisabled != true }.mapNotNull { link ->
                link.url?.let { ExternalLink(link.site, it, languageNamed(link.language)) }
            },
        )
    }

    private companion object {
        /** Of 100. Below it a tag is for a part of the story. */
        const val LEAST_RANK = 70
    }
}

internal class KitsuDetails(client: OkHttpClient) : DetailsSite {
    private val site = SiteGraphQl("https://kitsu.app/api/graphql", client)

    override suspend fun details(at: Place): Details? =
        site.ask(NeiroKitsuDetailsQuery("${at.remoteId}")).findMangaById?.let(::read)

    private fun read(manga: NeiroKitsuDetailsQuery.FindMangaById): Details {
        val origin = Origin.of(manga.subtype.name)
        val titles = manga.titles
        val credits = Credits(manga.staff.nodes.orEmpty().filterNotNull().map { it.person.name to it.role })
        return Details(
            title = titles.preferred,
            names = namesBeside(
                titles.preferred,
                titles.localized.map { (locale, name) -> nameOf(name as? String, tag(locale)) } +
                    nameOf(titles.original, tag(titles.originalLocale)) +
                    nameOf(titles.romanized, tag(titles.romanizedLocale)) +
                    titles.alternatives.orEmpty().map { nameOf(it) },
            ),
            authors = credits.authors,
            artists = credits.artists,
            description = SiteText.plain(manga.description["en"] as? String),
            tags = manga.categories.nodes.orEmpty().mapNotNull { it?.title?.get("en") as? String }.distinct(),
            status = statusOf(manga.status.rawValue),
            cover = manga.posterImage?.original?.url,
            banner = manga.bannerImage?.original?.url,
            originalLanguage = manga.originLanguages.firstOrNull() ?: origin?.language,
            contentRating = when (manga.ageRating) {
                AgeRatingEnum.G -> ContentRating.Everyone
                AgeRatingEnum.PG -> ContentRating.Teen
                AgeRatingEnum.R -> ContentRating.Mature
                AgeRatingEnum.R18 -> ContentRating.Adults
                else -> null
            },
            rating = ratingOf(manga.averageRating),
            year = yearOf(manga.startDate),
        )
    }

    /** Its "en-t-ja" is Japanese in Latin letters. */
    private fun tag(locale: String?): String? =
        if (locale?.startsWith("en-t-") == true) "${locale.removePrefix("en-t-")}-Latn" else locale
}

internal class ShikimoriDetails(client: OkHttpClient) : DetailsSite {
    private val site = SiteGraphQl("https://shikimori.io/api/graphql", client)

    override suspend fun details(at: Place): Details? =
        site.ask(NeiroShikimoriDetailsQuery("${at.remoteId}")).mangas.firstOrNull()?.let(::read)

    private fun read(manga: NeiroShikimoriDetailsQuery.Manga): Details {
        val origin = Origin.of(manga.kind?.name)
        val genres = manga.genres.orEmpty()
        val credits = Credits(manga.personRoles.orEmpty().map { it.person.name to it.rolesEn.joinToString() })
        return Details(
            title = manga.name,
            names = namesBeside(
                manga.name,
                listOf(
                    nameOf(manga.russian, "ru"),
                    nameOf(manga.english, "en"),
                    nameOf(manga.japanese, origin?.language),
                ) + manga.synonyms.map { nameOf(it) },
            ),
            authors = credits.authors,
            artists = credits.artists,
            description = SiteText.plain(manga.description),
            tags = genres.map { it.russian.ifBlank { it.name } }.distinct(),
            status = statusOf(manga.status?.rawValue),
            cover = manga.poster?.originalUrl,
            originalLanguage = origin?.language,
            contentRating = ageOf(genres.map { it.name }),
            rating = ratingOf(manga.score?.times(10)),
            year = manga.airedOn?.year,
            links = manga.externalLinks.orEmpty().mapNotNull { link ->
                // The others lead to scanlations
                val label = when (link.kind) {
                    ExternalLinkKindEnum.official_site -> "Official site"
                    ExternalLinkKindEnum.wikipedia -> "Wikipedia"
                    ExternalLinkKindEnum.anime_news_network -> "Anime News Network"
                    ExternalLinkKindEnum.twitter -> "Twitter"
                    else -> null
                }
                label?.let { ExternalLink(it, link.url) }
            },
            // What it calls publishers are magazines
            facts = magazines(manga.publishers.map { it.name }) +
                manga.licensors.orEmpty().map { Fact(Fact.Kind.LICENSEE, it) },
        )
    }
}

/** The user's own server at [url], asked through its source's [client]. */
internal class SuwayomiDetails(private val url: String, client: OkHttpClient) : DetailsSite {
    private val site = SiteGraphQl("$url/api/graphql", client)

    override suspend fun details(at: Place): Details? =
        site.ask(NeiroSuwayomiDetailsQuery(at.remoteId.toInt())).mangas.nodes.firstOrNull()?.let(::read)

    private fun read(manga: NeiroSuwayomiDetailsQuery.Node): Details = Details(
        title = manga.title,
        authors = manga.author.people(),
        artists = manga.artist.people(),
        description = SiteText.plain(manga.description),
        tags = manga.genre.distinct(),
        // Its states are the app's own
        status = MangaStatus.entries.find { it.name.equals(manga.status.name.replace("_", ""), ignoreCase = true) }
            ?.takeIf { it != MangaStatus.Unknown },
        cover = manga.thumbnailUrl?.let { "$url/${it.trimStart('/')}" },
        links = listOfNotNull(manga.realUrl?.let { ExternalLink(manga.source?.displayName ?: it, it) }),
    )

    private fun String?.people() = orEmpty().split(',').map(String::trim).filter(String::isNotEmpty).distinct()
}
