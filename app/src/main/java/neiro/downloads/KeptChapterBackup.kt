package neiro.downloads

import eu.kanade.tachiyomi.data.backup.models.BackupManga
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber
import neiro.library.SeriesKey
import tachiyomi.domain.manga.model.Manga

/**
 * A kept row in a backup, [BackupManga.neiroKeptChapters] (field 9200), by chapter URL: its record, and for a hidden
 * one the chapter as it was when it left the list.
 */
@Serializable
class BackupKeptChapter(
    @ProtoNumber(1) var url: String = "",
    @ProtoNumber(2) var origin: String? = null,
    @ProtoNumber(3) var pending: Boolean = false,
    @ProtoNumber(4) var hidden: Boolean = false,
    @ProtoNumber(5) var name: String = "",
    @ProtoNumber(6) var scanlators: List<String> = emptyList(),
    @ProtoNumber(7) var volume: String? = null,
    @ProtoNumber(8) var number: String? = null,
    @ProtoNumber(9) var language: String? = null,
    @ProtoNumber(10) var sourceOrder: Long = 0,
    @ProtoNumber(11) var read: Boolean = false,
    @ProtoNumber(12) var bookmark: Boolean = false,
    @ProtoNumber(13) var lastPageRead: Int = 0,
    @ProtoNumber(14) var dateFetch: Long = 0,
    @ProtoNumber(15) var dateUpload: Long? = null,
    @ProtoNumber(16) var hasMusic: Boolean = false,
    @ProtoNumber(17) var file: String? = null,
) {
    fun row() = KeptRow(
        origin = origin,
        pending = pending,
        file = file,
        hidden = if (!hidden) {
            null
        } else {
            HiddenRow(
                name = name,
                scanlators = scanlators,
                volume = volume,
                number = number,
                language = language,
                sourceOrder = sourceOrder,
                read = read,
                bookmark = bookmark,
                lastPageRead = lastPageRead,
                dateFetch = dateFetch,
                dateUpload = dateUpload,
                hasMusic = hasMusic,
            )
        },
    )

    companion object {
        fun of(url: String, row: KeptRow): BackupKeptChapter {
            val hidden = row.hidden ?: return BackupKeptChapter(url, row.origin, row.pending, file = row.file)
            return BackupKeptChapter(
                url = url,
                origin = row.origin,
                pending = row.pending,
                hidden = true,
                name = hidden.name,
                scanlators = hidden.scanlators,
                volume = hidden.volume,
                number = hidden.number,
                language = hidden.language,
                sourceOrder = hidden.sourceOrder,
                read = hidden.read,
                bookmark = hidden.bookmark,
                lastPageRead = hidden.lastPageRead,
                dateFetch = hidden.dateFetch,
                dateUpload = hidden.dateUpload,
                hasMusic = hidden.hasMusic,
                file = row.file,
            )
        }
    }
}

/**
 * A download of a series in a backup, [BackupManga.neiroFiles] (field 9600): the [chapter] in the file [name], by URL, null
 * when that is unclear. Only those a look at the names would get wrong ([ChapterFiles]); the rest it finds again.
 */
@Serializable
class BackupFile(
    @ProtoNumber(1) var name: String = "",
    @ProtoNumber(2) var chapter: String? = null,
    /** The user leaves it unclear. */
    @ProtoNumber(3) var isLeft: Boolean = false,
    /** All series an unclear one may be of, this one too. None: the version that wrote it didn't say. */
    @ProtoNumber(4) var series: List<BackupSeries> = emptyList(),
)

/** A series a [BackupFile] names, by Mihon's key for it. */
@Serializable
class BackupSeries(@ProtoNumber(1) var source: Long = 0, @ProtoNumber(2) var url: String = "")

/**
 * The kept rows in backups, and whose the downloads are ([BackupFile]): written with the chapters ([fill], from Mihon's manga backup), restored after the series and
 * their chapters ([restoring] before Mihon's manga restore, [KeptRestore.restore] at its end). Keyed by the series' source and URL and the chapter's
 * URL, never by ids.
 */
object KeptChapterBackup {

    /** Sets each of [backups]' kept rows and files, [mangas] being the series they were made from, in the same order. */
    suspend fun fill(mangas: List<Manga>, backups: List<BackupManga>) {
        val records = NotOnSource.store.all()
        mangas.zip(backups).forEach { (manga, backup) ->
            backup.neiroKeptChapters = records[SeriesKey.of(manga)].orEmpty()
                .map { (url, row) -> BackupKeptChapter.of(url, row) }
        }
        NotOnSource.graph().chapterFiles.exceptions(mangas, backups).zip(backups)
            .forEach { (files, backup) -> backup.neiroFiles = files }
    }

    /**
     * Called before Mihon restores [backups]: notes the library, and which of their kept rows' URLs each series has a
     * chapter at now.
     * [KeptRestore.restore] adds the kept rows after the restore, never onto one of those: a chapter the series has
     * without a record is one its source lists here, and a record would take it out of the list and lose its state.
     */
    suspend fun restoring(backups: List<BackupManga>): KeptRestore {
        val store = NotOnSource.store
        val withRecords = backups.filter { it.neiroKeptChapters.isNotEmpty() || it.neiroFiles.isNotEmpty() }
        val before = withRecords.associate { backup ->
            val key = SeriesKey(backup.source, backup.url)
            key to store.chapterUrls(key)
        }
        return KeptRestore(withRecords, before, NotOnSource.graph().chapterFiles.beforeRestore())
    }
}

/** The kept rows of a backup being restored, with the chapter URLs their series and the [library] had before Mihon's restore. */
class KeptRestore internal constructor(
    private val backups: List<BackupManga>,
    private val before: Map<SeriesKey, Set<String>>,
    private val library: Set<SeriesKey>,
) {
    /**
     * Adds the kept rows to their series, after Mihon restored them: only for chapters the restore brought (no chapter
     * at the URL before), a series' current record for a URL winning over the backup's, and a hidden one only where
     * the series has no chapter at its URL now. Then whose their files are, unless that is known here.
     */
    suspend fun restore() {
        val store = NotOnSource.store
        store.transaction {
            backups.forEach { backup ->
                val key = SeriesKey(backup.source, backup.url)
                val listed = before[key].orEmpty()
                val rows = backup.neiroKeptChapters.filter { it.url !in listed }.associate { it.url to it.row() }
                store.restore(key, rows)
            }
        }
        val graph = NotOnSource.graph()
        backups.filter { it.neiroFiles.isNotEmpty() }.forEach { backup ->
            graph.mangaRepository.getMangaByUrlAndSourceId(backup.url, backup.source)
                ?.let { graph.chapterFiles.restore(it, backup.neiroFiles) }
        }
        graph.chapterFiles.lookAgain(library)
    }
}
