package neiro.oldmusic

import kotlinx.serialization.Serializable
import tachiyomi.core.metadata.comicinfo.ComicInfo

/** `bgm.json`, where Neiro up to 0.21.3.45 listed a download's music. */
@Serializable
data class LegacyStoredMusic(
    /** Track id to the file holding it. */
    val files: Map<String, String> = emptyMap(),
    /** Image file name to the id of the track that plays over it. */
    val cues: Map<String, String> = emptyMap(),
) {
    /** The same music as ComicInfo.xml lists it, for a chapter with pages called [pageNames]. */
    fun toMusic(pageNames: List<String?>): ComicInfo.Music = ComicInfo.Music(
        pageNames.indices.filter { pageNames[it] in cues }
            .groupBy { cues.getValue(pageNames[it]!!) }
            .map { (id, pages) -> ComicInfo.Track(id, files[id], pages.joinToString(",")) },
    )
}
