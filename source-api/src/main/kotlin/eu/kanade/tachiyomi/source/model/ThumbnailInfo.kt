package eu.kanade.tachiyomi.source.model

/** A chapter thumbnail as the keiyoushi preview stub has it; tachiyomix 1.7 has [SChapter.Thumbnail]. */
@Suppress("UNUSED")
class ThumbnailInfo(
    val url: String?,
    val aspectRatio: Double = 1.0,
)
