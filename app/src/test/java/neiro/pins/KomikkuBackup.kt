@file:Suppress("DEPRECATION")

package neiro.pins

import eu.kanade.tachiyomi.source.model.UpdateStrategy
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber
import mihon.core.common.extensions.JsonObjectEmptyBytes

/**
 * `BackupManga` of Komikku 1.14.2 as it is there, but for the lists of other classes (chapters, tracking, history, merged
 * series and gallery metadata), and what its `MangaRestorer` and `MangaBackupCreator` do with a user's edits. TachiyomiSY
 * has the same numbers.
 */
@Serializable
internal class KomikkuBackup(
    @ProtoNumber(1) var source: Long,
    @ProtoNumber(2) var url: String,
    @ProtoNumber(3) var title: String = "",
    @ProtoNumber(4) var artist: String? = null,
    @ProtoNumber(5) var author: String? = null,
    @ProtoNumber(6) var description: String? = null,
    @ProtoNumber(7) var genre: List<String> = emptyList(),
    @ProtoNumber(8) var status: Int = 0,
    @ProtoNumber(9) var thumbnailUrl: String? = null,
    @ProtoNumber(13) var dateAdded: Long = 0,
    @ProtoNumber(14) var viewer: Int = 0,
    @ProtoNumber(17) var categories: List<Long> = emptyList(),
    @ProtoNumber(100) var favorite: Boolean = true,
    @ProtoNumber(101) var chapterFlags: Int = 0,
    @ProtoNumber(103) var viewer_flags: Int? = null,
    @ProtoNumber(105) var updateStrategy: UpdateStrategy = UpdateStrategy.ALWAYS_UPDATE,
    @ProtoNumber(106) var lastModifiedAt: Long = 0,
    @ProtoNumber(107) var favoriteModifiedAt: Long? = null,
    @ProtoNumber(108) var excludedScanlators: List<String> = emptyList(),
    @ProtoNumber(109) var version: Long = 0,
    @ProtoNumber(110) var notes: String = "",
    @ProtoNumber(111) var initialized: Boolean = false,
    @ProtoNumber(112) var memo: ByteArray = JsonObjectEmptyBytes,

    // SY specific values
    @ProtoNumber(602) var customStatus: Int = 0,
    @ProtoNumber(603) var customThumbnailUrl: String? = null,

    // J2K specific values
    @ProtoNumber(800) var customTitle: String? = null,
    @ProtoNumber(801) var customArtist: String? = null,
    @ProtoNumber(802) var customAuthor: String? = null,
    // skipping 803 due to using duplicate value in previous builds
    @ProtoNumber(804) var customDescription: String? = null,
    @ProtoNumber(805) var customGenre: List<String>? = null,
) {
    /** What it shows of a series: a value of the user's, null for none, or the source's. */
    data class Shown(
        val title: String,
        val author: String?,
        val artist: String?,
        val thumbnailUrl: String?,
        val description: String?,
        val genre: List<String>?,
        val status: Long,
    )

    /** `getCustomMangaInfo` over `getMangaImpl`, as `Manga` puts them together. */
    fun shown() = Shown(
        title = customTitle ?: title,
        author = customAuthor ?: author,
        artist = customArtist ?: artist,
        thumbnailUrl = customThumbnailUrl ?: thumbnailUrl,
        description = customDescription ?: description,
        genre = customGenre ?: genre,
        status = customStatus.takeUnless { it == 0 }?.toLong() ?: status.toLong(),
    )
}
