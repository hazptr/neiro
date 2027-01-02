package neiro.track

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive

/** What MangaBaka's `v2/series/match` answers, which has other names for what a [CatalogEntry] has. */
@Serializable
internal class MangaBakaMatches(private val data: List<Entry>) {

    val entries: List<CatalogEntry> get() = data.map { it.toCatalogEntry() }

    @Serializable
    class Entry(
        private val id: Long,
        private val type: String,
        private val source: Map<String, CatalogEntry.SourceId?>,
        private val titles: List<Title>,
        @SerialName("merged_with") private val mergedWith: Long? = null,
        private val published: Published? = null,
        private val cover: Cover? = null,
        private val authors: List<String>? = null,
        private val artists: List<String>? = null,
        private val tags: List<Tag>? = null,
        @SerialName("total_chapters") private val totalChapters: JsonPrimitive? = null,
    ) {
        fun toCatalogEntry() = CatalogEntry(
            id = id,
            type = type,
            mergedWith = mergedWith,
            source = source,
            title = title()?.title,
            titles = titles.map { CatalogEntry.Title(it.title) },
            year = published?.start?.substringBefore('-')?.toIntOrNull(),
            cover = cover?.x350?.let { CatalogEntry.Cover(CatalogEntry.Cover.Sizes(it)) },
            authors = authors,
            artists = artists,
            genres = tags?.filter { it.isGenre }?.map { it.name },
            totalChapters = totalChapters,
        )

        /** The English one, else one in Latin letters: each language has its main one. */
        private fun title(): Title? = titles.filter { it.isPrimary }.ifEmpty { titles }.let { main ->
            main.find { it.language == "en" } ?: main.find { it.language?.endsWith("-Latn") == true }
                ?: main.firstOrNull()
        }
    }

    @Serializable
    class Title(
        val title: String,
        val language: String? = null,
        @SerialName("is_primary") val isPrimary: Boolean = false,
    )

    @Serializable
    class Published(@SerialName("start_date") val start: String? = null)

    @Serializable
    class Cover(val x350: String? = null)

    @Serializable
    class Tag(val name: String, @SerialName("is_genre") val isGenre: Boolean = false)
}
