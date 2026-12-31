package neiro.story

import androidx.compose.runtime.Immutable
import dev.icerock.moko.resources.StringResource
import tachiyomi.domain.manga.model.MangaTracker

/**
 * A series on a tracker, or about to be, whose [site] sources may name too: how far it is there, and the score given it,
 * null without one.
 */
@Immutable
data class StoryTrack(
    val trackerId: Long,
    val site: MangaTracker?,
    /** Null for one that isn't on the list yet, which gets that of the app. */
    val status: StringResource?,
    val place: Double?,
    val score: String?,
)
