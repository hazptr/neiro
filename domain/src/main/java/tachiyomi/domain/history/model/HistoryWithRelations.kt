package tachiyomi.domain.history.model

import tachiyomi.domain.manga.model.MangaCover
import kotlin.time.Instant

data class HistoryWithRelations(
    val id: Long,
    val chapterId: Long,
    val mangaId: Long,
    val title: String,
    val chapterNumber: Double,
    val readAt: Instant?,
    val readDuration: Long,
    val coverData: MangaCover,
    // Neiro: what the source calls it, where the user gave it another title (neiro.details)
    val sourceTitle: String = title,
)
