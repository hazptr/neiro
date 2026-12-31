package neiro.trackers

import eu.kanade.tachiyomi.network.HttpException
import kotlinx.serialization.json.JsonObject
import tachiyomi.domain.manga.model.ContentRating
import tachiyomi.domain.manga.model.ExternalLink
import tachiyomi.domain.manga.model.MangaStatus

/** Without a login it hides the adult ones; [own] is asked for those, null while the user isn't logged in. */
internal class BangumiDetails(private val http: SiteHttp, private val own: () -> SiteHttp?) : DetailsSite {
    override suspend fun details(at: Place): Details? {
        val url = "https://api.bgm.tv/v0/subjects/${at.remoteId}"
        http.get(url)?.let { return read(it) }
        // Whether there is one, only a login tells
        val asUser = own() ?: throw HttpException(UNAUTHORIZED)
        return asUser.get(url)?.let(::read)
    }

    private fun read(subject: JsonObject): Details {
        val title = subject.text("name")
        val box = subject.parts("infobox").associateBy { it.text("key") }

        // A text, or a list of texts of which some have a label
        fun lines(key: String): List<Pair<String?, String>> = box[key]?.let { line ->
            line.text("value")?.let { listOf(null to it) }
                ?: line.parts("value").mapNotNull { part -> part.text("v")?.let { part.text("k") to it } }
        }.orEmpty()

        fun people(vararg keys: String): List<String> = keys.flatMap(::lines).flatMap { (_, names) ->
            names.replace(CHAPTERS, "").split(PEOPLE).map(String::trim).filter(String::isNotEmpty)
        }.distinct()

        val kinds = subject.texts("meta_tags")
        val tags = subject.parts("tags")
        val most = tags.maxOfOrNull { it.number("count") ?: 0.0 } ?: 0.0
        return Details(
            title = title,
            names = namesBeside(
                title,
                listOf(nameOf(subject.text("name_cn"), "zh")) + lines("别名").map { nameOf(it.second) },
            ),
            authors = people("作者", "原作", "脚本"),
            artists = people("作画").ifEmpty { people("作者") },
            description = SiteText.plain(subject.text("summary")),
            // Anyone may write one: those that many wrote here and for others too, and that say what it is about
            tags = tags.filter {
                (it.number("count") ?: 0.0) * 10 >= most && (it.number("total_count") ?: 0.0) >= LEAST_USES
            }.mapNotNull { it.text("name") }.filter { it !in kinds && it !in NO_TAGS && yearOf(it) == null },
            status = when {
                "已完结" in kinds -> MangaStatus.Completed
                "连载中" in kinds -> MangaStatus.Ongoing
                else -> null
            },
            cover = subject.part("images")?.text("large"),
            originalLanguage = when {
                "日本" in kinds -> "ja"
                "韩国" in kinds -> "ko"
                else -> null
            },
            contentRating = ContentRating.Adults.takeIf { subject.text("nsfw") == "true" },
            rating = subject.part("rating")?.let { ratingOf(it.number("score")?.times(10)) },
            // "date" is the day of its first volume
            year = yearOf(lines("开始").firstOrNull()?.second ?: subject.text("date")),
            links = lines("链接").filter { it.second.startsWith("http") }
                .map { (label, url) -> ExternalLink(label ?: url, url) },
            facts = people("出版社").map { Fact(Fact.Kind.PUBLISHER, it) } + magazines(people("连载杂志")),
        )
    }

    private companion object {
        const val UNAUTHORIZED = 401
        const val LEAST_USES = 1000

        /** "（365-）": the chapters someone did. */
        val CHAPTERS = Regex("""[（(][\d\s,~-]+[)）]""")
        val PEOPLE = Regex("""[→、，]""")

        /** What kind of thing it is, by those who write it as a tag. */
        val NO_TAGS = setOf("漫画", "日本漫画", "漫画系列", "系列", "日本", "韩国", "中国", "韩漫", "国漫", "已完结", "完结", "连载中")
    }
}
