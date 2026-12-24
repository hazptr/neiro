package neiro.uploads

import eu.kanade.tachiyomi.data.backup.models.BackupManga
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.protobuf.ProtoNumber
import neiro.downloads.ChapterIdentity
import neiro.series.SeriesKey
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ChapterUpdate
import tachiyomi.domain.chapter.model.toChapterNumber
import tachiyomi.domain.manga.model.Manga

/**
 * An upload the reader picked for its chapter, by its [url]. The rest finds the same groups' new upload of the chapter
 * when that one is gone. Also what a backup holds ([BackupManga.neiroUploadPicks], field 9400).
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
            number = chapter.number,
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

    fun encode(picks: List<UploadPick>): String? =
        picks.ifEmpty { null }?.let { json.encodeToString(serializer, it) }

    fun decode(text: String): List<UploadPick> = try {
        json.decodeFromString(serializer, text)
    } catch (_: SerializationException) {
        emptyList()
    } catch (_: IllegalArgumentException) {
        emptyList()
    }

    /**
     * Stores [picked] for the chapter of [manga] that has the uploads [cell] (null: automatic again). A chapter read or
     * bookmarked in any upload is so in the picked one.
     */
    suspend fun set(manga: Manga, cell: List<Chapter>, picked: Chapter?) {
        val preference = ChapterUploadsPreferences.instance.picks(manga)
        preference.set(with(preference.get(), cell, picked))
        if (picked == null) return
        val isRead = !picked.read && cell.any { it.read }
        val isBookmarked = !picked.bookmark && cell.any { it.bookmark }
        if (!isRead && !isBookmarked) return
        ShownUploads.graph.chapterRepository.updateAll(
            listOf(
                ChapterUpdate(picked.id) {
                    if (isRead) read = true
                    if (isBookmarked) bookmark = true
                },
            ),
        )
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(UploadPick.serializer())
}

/** The picks in backups: written with the chapters, restored after their series. */
object UploadPickBackup {

    /** Sets each of [backups]' picks, [mangas] being the series they were made from, in the same order. */
    fun fill(mangas: List<Manga>, backups: List<BackupManga>) {
        val preferences = ChapterUploadsPreferences.instance
        mangas.zip(backups) { manga, backup -> backup.neiroUploadPicks = preferences.picks(manga).get() }
    }

    /** Adds the picks of [backups] to their series, which are in the database by now; a series' own win. */
    fun restore(backups: List<BackupManga>) {
        val preferences = ChapterUploadsPreferences.instance
        backups.filter { it.neiroUploadPicks.isNotEmpty() }.forEach { backup ->
            val preference = preferences.picks(SeriesKey(backup.source, backup.url))
            preference.set(UploadPicks.merged(preference.get(), backup.neiroUploadPicks))
        }
    }
}
