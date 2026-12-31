package neiro.preview

import dev.icerock.moko.resources.StringResource
import tachiyomi.domain.manga.model.ContentRating
import tachiyomi.i18n.MR

internal fun contentRatingLabel(rating: ContentRating): StringResource = when (rating) {
    ContentRating.Everyone -> MR.strings.preview_content_everyone
    ContentRating.Teen -> MR.strings.preview_content_teen
    ContentRating.Mature -> MR.strings.preview_content_mature
    ContentRating.Adults -> MR.strings.preview_content_adults
}
