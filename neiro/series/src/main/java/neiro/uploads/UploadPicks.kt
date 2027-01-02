package neiro.uploads

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.protobuf.ProtoNumber
import neiro.chapters.chapterNumber
import neiro.chapters.isRecognizedNumber
import neiro.chapters.toChapterNumber
import neiro.downloads.ChapterIdentity
import tachiyomi.domain.chapter.model.Chapter

/**
 * An upload the reader picked for its chapter, by its [url]. The rest finds the same groups' new upload of the chapter
 * when that one is gone. Also what a backup holds (`BackupManga.neiroUploadPicks`, field 9400).
 */
@Serializable
data class UploadPick(
    @ProtoNumber(1) val url: String = "",
    @ProtoNumber(2) val number: String? = null,
    @ProtoNumber(3) val volume: String? = null,
    @ProtoNumber(4) val language: String? = null,
    @ProtoNumber(5) val groups: List<String> = emptyList(),
) {
    /** Whether [chapter] is these groups' upload of the chapter picked. */
    fun matches(chapter: Chapter): Boolean {
        val volumeNow = ChapterIdentity.volumeOf(chapter)
        return chapter.isRecognizedNumber &&
            number.toChapterNumber() == chapter.chapterNumber &&
            (volume == null || volumeNow == null || volume == volumeNow) &&
            language == ChapterIdentity.languageOf(chapter, null) &&
            groups.toSet() == ChapterIdentity.groupKeys(chapter)
    }

    companion object {
        fun of(chapter: Chapter) = UploadPick(
            url = chapter.url,
            number = chapter.number?.toString(),
            volume = ChapterIdentity.volumeOf(chapter),
            language = ChapterIdentity.languageOf(chapter, null),
            groups = ChapterIdentity.groupKeys(chapter).sorted(),
        )
    }
}

/** A series' picks, oldest first. */
object UploadPicks {

    /** Finds each chapter's pick: the latest that names one of its uploads or, for an upload that is gone, matches. */
    class Lookup(picks: List<UploadPick>, cells: List<List<Chapter>>) {
        private val places = HashMap<String, Int>()
        private val gone: List<IndexedValue<UploadPick>>

        init {
            picks.forEachIndexed { index, pick -> places[pick.url] = index }
            gone = if (picks.isEmpty()) {
                emptyList()
            } else {
                val urls = cells.flatMapTo(HashSet()) { cell -> cell.map { it.url } }
                picks.withIndex().filter { it.value.url !in urls }
            }
        }

        fun pick(cell: List<Chapter>): Chapter? {
            if (places.isEmpty()) return null
            return cell.mapNotNull { chapter ->
                val place = places[chapter.url] ?: gone.lastOrNull { it.value.matches(chapter) }?.index
                place?.let { it to chapter }
            }.maxByOrNull { it.first }?.second
        }
    }

    /** [picks] with [picked] for the chapter that has the uploads [cell]; null goes back to the automatic choice. */
    fun with(picks: List<UploadPick>, cell: List<Chapter>, picked: Chapter?): List<UploadPick> {
        val urls = cell.mapTo(HashSet()) { it.url }
        val others = picks.filterNot { pick -> pick.url in urls || cell.any(pick::matches) }
        return others + listOfNotNull(picked?.let(UploadPick::of))
    }

    /** [current] and those of [restored] for other uploads, which count as older. */
    fun merged(current: List<UploadPick>, restored: List<UploadPick>): List<UploadPick> {
        val urls = current.mapTo(HashSet()) { it.url }
        return restored.filter { it.url.isNotEmpty() && it.url !in urls } + current
    }

    fun encode(picks: List<UploadPick>): String? = picks.ifEmpty { null }?.let { json.encodeToString(serializer, it) }

    fun decode(text: String): List<UploadPick> = try {
        json.decodeFromString(serializer, text)
    } catch (_: IllegalArgumentException) {
        emptyList()
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(UploadPick.serializer())
}
