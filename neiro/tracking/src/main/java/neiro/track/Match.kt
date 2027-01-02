package neiro.track

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable
import tachiyomi.domain.manga.model.MangaTracker

/**
 * An entry that may be a series, from MangaBaka or, with [isFromCatalog] false, from one tracker's own search. [type]
 * is the site's word ("manga", "Light novel"), [ids] are its entries on the trackers.
 */
@Immutable
@Serializable
data class Match(
    val title: String,
    val type: String,
    val year: Int?,
    val cover: String,
    val ids: Map<MangaTracker, String>,
    val isFromCatalog: Boolean = true,
) {
    companion object {
        fun of(entry: CatalogEntry) = Match(
            title = entry.title.orEmpty(),
            type = entry.type,
            year = entry.year,
            cover = entry.cover?.x150?.x2.orEmpty(),
            ids = entry.ids,
        )
    }
}
