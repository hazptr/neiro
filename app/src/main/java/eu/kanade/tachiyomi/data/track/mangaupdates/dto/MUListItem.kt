package eu.kanade.tachiyomi.data.track.mangaupdates.dto

import eu.kanade.tachiyomi.data.database.models.Track
import eu.kanade.tachiyomi.data.track.mangaupdates.MangaUpdates.Companion.READING_LIST
import eu.kanade.tachiyomi.data.track.mangaupdates.MangaUpdates.Companion.WISH_LIST
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class MUListItem(
    val series: MUSeries? = null,
    @SerialName("list_id")
    val listId: Long? = null,
    val status: MUStatus? = null,
    val priority: Int? = null,
) {
    @IgnorableReturnValue
    fun copyTo(track: Track): Track {
        return track.apply {
            this.status = listId ?: READING_LIST
            // Neiro: a new entry there has 1 of both, more is what the user read
            this.last_volume_read = if (listId == WISH_LIST && (this@MUListItem.status?.volume ?: 0) <= 1) {
                0.0
            } else {
                this@MUListItem.status?.volume?.toDouble() ?: 0.0
            }
            this.last_chapter_read = if (listId == WISH_LIST && (this@MUListItem.status?.chapter ?: 0) <= 1) {
                0.0
            } else {
                this@MUListItem.status?.chapter?.toDouble() ?: 0.0
            }
        }
    }
}
