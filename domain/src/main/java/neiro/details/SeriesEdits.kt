package neiro.details

import androidx.compose.runtime.Immutable
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import tachiyomi.domain.manga.model.ContentRating
import tachiyomi.domain.manga.model.ExternalLink
import tachiyomi.domain.manga.model.ExtraInfo
import tachiyomi.domain.manga.model.MangaRating
import tachiyomi.domain.manga.model.MangaStats
import tachiyomi.domain.manga.model.MangaStatus
import kotlin.jvm.JvmInline

/** Who offered a value the user took, stored as `kind:which`: a tracker, and room for others. */
@Serializable
@JvmInline
value class Origin(val key: String) {
    companion object {
        fun tracker(id: Long) = Origin("tracker:$id")
    }
}

/** A [value] in the place of the source's: typed, or a copy of what [from] had. */
@Serializable
@Immutable
data class Edit<out T>(val value: T, val from: Origin? = null)

/**
 * What a user changed of a series' [SeriesDetails], field by field; null and an empty [ListEdit] for what they left to
 * the source. A blank text and a null value are edits: the field shows nothing.
 */
@Serializable
@Immutable
data class SeriesEdits(
    val title: Edit<String>? = null,
    val author: Edit<String>? = null,
    val artist: Edit<String>? = null,
    val description: Edit<String>? = null,
    val status: Edit<
        @Serializable(StatusCode::class)
        MangaStatus,
        >? = null,
    val genre: ListEdit<String> = ListEdit(),
    val banner: Edit<String>? = null,
    val altTitles: ListEdit<String> = ListEdit(),
    val links: ListEdit<ExternalLink> = ListEdit(),
    val info: ListEdit<ExtraInfo> = ListEdit(),
    val originalLanguage: Edit<String>? = null,
    val language: Edit<String>? = null,
    val contentRating: Edit<
        @Serializable(ContentRatingCode::class)
        ContentRating?,
        >? = null,
    val score: Edit<Int?>? = null,
    val votes: Edit<Int?>? = null,
    val views: Edit<Long?>? = null,
    val likes: Edit<Long?>? = null,
    val followers: Edit<Long?>? = null,
    /** The web address of the cover the user gave, which is the app's own custom cover and none of the [SeriesDetails]. */
    val cover: Edit<String>? = null,
) {
    val isEmpty: Boolean get() = this == NONE

    /** What the series shows, its source having [given] these. An edited title leaves the source's as another one. */
    fun on(given: SeriesDetails): SeriesDetails {
        val titles = ListField.AltTitles.shown(given.altTitles, altTitles)
        return SeriesDetails(
            title = title?.value ?: given.title,
            author = author.over(given.author),
            artist = artist.over(given.artist),
            description = description.over(given.description),
            status = status?.value ?: given.status,
            genre = given.genre.let { ListField.Genre.shown(it.orEmpty(), genre).ifEmpty { it?.let { emptyList() } } },
            banner = banner.over(given.banner),
            altTitles = if (title == null || given.title in titles) titles else titles + given.title,
            externalLinks = ListField.Links.shown(given.externalLinks, links),
            extraInfo = ListField.Info.shown(given.extraInfo, info),
            originalLanguage = originalLanguage.over(given.originalLanguage),
            language = language.over(given.language),
            contentRating = if (contentRating == null) given.contentRating else contentRating.value,
            rating = rating(given.rating),
            stats = MangaStats(
                views = if (views == null) given.stats.views else views.value,
                likes = if (likes == null) given.stats.likes else likes.value,
                followers = if (followers == null) given.stats.followers else followers.value,
            ),
        )
    }

    private fun rating(given: MangaRating?): MangaRating? {
        if (score == null && votes == null) return given
        val shown = if (score == null) given?.score else score.value
        // No votes means that the score says nothing, which one of the user's does
        val count = if (votes == null) given?.votes?.takeUnless { score != null && it == 0 } else votes.value
        return shown?.let { MangaRating(it, count) }
    }

    /** Only what differs from what the source has [given]: the same value is no edit, so the field goes on updating. */
    fun against(given: SeriesDetails) = SeriesEdits(
        title = title.trimmed().unlessSame(given.title.trim())?.takeIf { it.value.isNotEmpty() },
        author = author.trimmed().unlessSame(given.author.orEmpty().trim()),
        artist = artist.trimmed().unlessSame(given.artist.orEmpty().trim()),
        description = description.trimmed().unlessSame(given.description.orEmpty().trim()),
        status = status.unlessSame(given.status),
        genre = ListField.Genre.against(given.genre.orEmpty(), genre),
        banner = banner.trimmed().unlessSame(given.banner.orEmpty().trim()),
        altTitles = ListField.AltTitles.against(given.altTitles, altTitles),
        links = ListField.Links.against(given.externalLinks, links),
        info = ListField.Info.against(given.extraInfo, info),
        originalLanguage = originalLanguage.trimmed().unlessSame(given.originalLanguage.orEmpty().trim()),
        language = language.trimmed().unlessSame(given.language.orEmpty().trim()),
        contentRating = contentRating.unlessSame(given.contentRating),
        score = score?.copy(value = score.value?.coerceIn(0, MOST_SCORE)).unlessSame(given.rating?.score),
        votes = votes.unlessSame(given.rating?.votes),
        views = views.unlessSame(given.stats.views),
        likes = likes.unlessSame(given.stats.likes),
        followers = followers.unlessSame(given.stats.followers),
        cover = cover.trimmed()?.takeIf { isLinkToKeep(it.value) },
    )

    /**
     * What to store of these where [stored] is: fields that didn't change stay as they are, with all that this version
     * doesn't know or can't read.
     */
    fun over(stored: JsonObject): JsonObject = changedFrom(of(stored), stored)

    /** The edits [on] with those fields as they are here that somebody changed since they were [old]. */
    fun changedFrom(old: SeriesEdits, on: SeriesEdits): SeriesEdits = of(changedFrom(old, on.fields()))

    private fun changedFrom(old: SeriesEdits, on: JsonObject): JsonObject {
        val before = old.fields()
        val after = fields()
        val unchanged = on.filterKeys { after[it] == before[it] }
        return JsonObject(unchanged + after.filter { (key, value) -> value != before[key] })
    }

    private fun fields(): JsonObject = JSON.encodeToJsonElement(this).jsonObject

    fun encoded(): String = JSON.encodeToString(this)

    companion object {
        val NONE = SeriesEdits()

        private const val MOST_SCORE = 100

        private val JSON = Json { ignoreUnknownKeys = true }

        /** The edits in [text], as [of] reads them. Throws [IllegalArgumentException] for what isn't [encoded] edits. */
        fun decoded(text: String): SeriesEdits = try {
            JSON.decodeFromString(text)
        } catch (_: SerializationException) {
            of(fields(text))
        }

        /** The fields in [text], whatever they are. Throws [IllegalArgumentException] for what isn't [encoded] edits. */
        fun fields(text: String): JsonObject = JSON.parseToJsonElement(text).jsonObject

        /** The edits in [stored], without a field in a form this version can't read. */
        fun of(stored: JsonObject): SeriesEdits = JSON.decodeFromJsonElement(
            JsonObject(stored.filter { (key, value) -> isReadable(JsonObject(mapOf(key to value))) }),
        )

        private fun isReadable(field: JsonObject): Boolean = try {
            val _ = JSON.decodeFromJsonElement<SeriesEdits>(field)
            true
        } catch (_: SerializationException) {
            false
        }

        private fun Edit<String>?.over(given: String?): String? =
            if (this == null) given else value.takeIf(String::isNotEmpty)

        private fun Edit<String>?.trimmed(): Edit<String>? = this?.copy(value = value.trim())

        /** For what was typed or copied. A value that follows another source would have to stay. */
        private fun <T> Edit<T>?.unlessSame(given: T): Edit<T>? = this?.takeIf { it.value != given }
    }
}

/** A series as its source has it, with the user's [edits]. */
@Immutable
data class EditedSeries(val given: SeriesDetails, val edits: SeriesEdits)

internal object StatusCode : KSerializer<MangaStatus> {
    override val descriptor = PrimitiveSerialDescriptor("neiro.details.StatusCode", PrimitiveKind.INT)
    override fun serialize(encoder: Encoder, value: MangaStatus) = encoder.encodeInt(value.code)
    override fun deserialize(decoder: Decoder) = MangaStatus.fromCode(decoder.decodeInt())
}

internal object ContentRatingCode : KSerializer<ContentRating> {
    override val descriptor = PrimitiveSerialDescriptor("neiro.details.ContentRatingCode", PrimitiveKind.INT)
    override fun serialize(encoder: Encoder, value: ContentRating) = encoder.encodeInt(value.code)

    // One this version doesn't know is newer, and never shown as harmless
    override fun deserialize(decoder: Decoder) = ContentRating.fromCode(decoder.decodeInt()) ?: ContentRating.Adults
}
