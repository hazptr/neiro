package neiro.downloads

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.data.download.DownloadCache
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.source.Source
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import neiro.data.db.NeiroDb
import neiro.library.SeriesKey
import neiro.migration.DownloadFiles
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager

/**
 * A download as it is stored: its [name] (on disk, `.cbz` included when known, else as the download index names it), the
 * [chapter] whose it is (null: one no chapter finds) and its size in [bytes], -1 while unknown. [unclear]: what is known of
 * it while it may be one of several chapters.
 */
class StoredDownload(val name: String, val chapter: Chapter?, val bytes: Long, val unclear: FileEntry?)

/**
 * What [manga] has in a download [folder], with its [kept] rows that show; of null what no series has there. [source]: the
 * first that has the folder's name, and whether one of them [isInstalled] or [isStub].
 */
class DownloadRow(
    val folder: FolderRef,
    val source: Source?,
    val isInstalled: Boolean,
    val isStub: Boolean,
    val manga: Manga?,
    val kept: Map<String, KeptRow>,
    val files: List<StoredDownload>,
)

/** Every download there is, by series, for the list of downloads: whose row each file is in is decided here. */
@Inject
@SingleIn(AppScope::class)
class DownloadRows(
    private val provider: DownloadProvider,
    private val cache: DownloadCache,
    private val sourceManager: SourceManager,
    private val getManga: GetManga,
    private val chapterRepository: ChapterRepository,
    private val db: NeiroDb,
    private val chapterFiles: ChapterFiles,
    private val keptChapters: KeptChapters,
    private val sizes: DownloadSizes,
    private val files: DownloadFiles,
) {
    /** Waits until what a stopped move left is put right. */
    suspend fun awaitSettled() = files.awaitSweep()

    /** The download index rebuilt from disk (Mihon's "Reindex downloads"), and the sizes after it. */
    fun reindex() = chapterFiles.reindex()

    /**
     * Every series folder with downloads, once for each series that has some in it, but those of the series in [hidden]
     * (locked views hide them). What nobody has in a folder several series may have is in a row without one.
     */
    suspend fun all(hidden: Set<Long>): List<DownloadRow> = withContext(Dispatchers.IO) {
        cache.awaitIndex()
        val stored = cache.folders()
        val installed = sourceManager.getOnlineSources().associateBy { it.id }
        val stubs = sourceManager.getStubSources().associateBy { it.id }
        val sizes = this@DownloadRows.sizes.read()
        val sources = HashMap<Long, Source>()
        suspend fun sourceOf(id: Long): Source =
            sources.getOrPut(id) { installed[id] ?: stubs[id] ?: sourceManager.getOrStub(id) }
        val knownDirs = (installed.values + stubs.values).mapTo(HashSet()) {
            provider.getSourceDirName(it).lowercase()
        }

        class Folder(val ref: FolderRef) {
            val ids = LinkedHashSet<Long>()
            val names = LinkedHashSet<String>()
        }
        val folders = LinkedHashMap<FolderRef, Folder>()
        fun folder(ref: FolderRef) =
            folders.getOrPut(FolderRef(ref.source.lowercase(), ref.series.lowercase())) { Folder(ref) }
        stored.forEach { (id, series) ->
            val sourceDir = provider.getSourceDirName(sourceOf(id))
            series.forEach { (name, chapters) ->
                if (chapters.isEmpty()) return@forEach
                folder(FolderRef(sourceDir, name)).apply {
                    ids += id
                    names += chapters
                }
            }
        }
        sizes?.folders.orEmpty().filter { it.source.lowercase() !in knownDirs }.forEach { indexed ->
            folder(indexed.ref).names += indexed.entries.keys.map { it.cacheName }
        }

        val records = keptChapters.all()
        val owners = ownersOf(folders.values.flatMapTo(HashSet()) { it.ids })
        val hiddenKeys = keysOf(hidden)
        val byFolder = owners.groupBy { it.key.source to it.folder }
        folders.values.flatMap { folder ->
            val ref = folder.ref
            val sized = sizes?.of(ref)
            val names = folder.names.map { sized.diskName(it) }
            val theirs = folder.ids.flatMap { byFolder[it to ref.series.lowercase()].orEmpty() }
                .sortedWith(compareBy({ !it.isFavorite }, { it.id }))
            val mangas = theirs.mapNotNull { getManga.await(it.id) }
            val entries = mangas.firstOrNull()?.let { chapterFiles.look(it, names.toSet()) }
                ?: provider.neiroIndex.folder(ref.key)
            val source = folder.ids.firstOrNull()?.let { sourceOf(it) }
            rowsOf(names, mangas, entries, hiddenKeys).map { (manga, names) ->
                val chapterOf = HashMap<String, Chapter>()
                var kept = emptyMap<String, KeptRow>()
                if (manga != null) {
                    val chapters = chapterRepository.getChapterByMangaId(manga.id).sortedBy { it.sourceOrder }
                    kept = records[SeriesKey.of(manga)].orEmpty().filterValues { it.hidden == null }
                    chapterFiles.chapterOf(manga, chapters, names).forEach { (file, chapter) ->
                        chapterOf[collisionKey(file)] = chapter
                    }
                }
                DownloadRow(
                    folder = ref,
                    source = source,
                    isInstalled = folder.ids.any { it in installed },
                    isStub = folder.ids.any { it in stubs },
                    manga = manga,
                    kept = kept,
                    files = names.map { name ->
                        StoredDownload(
                            name = name,
                            chapter = chapterOf[collisionKey(name)],
                            bytes = sized?.entries?.get(name) ?: -1,
                            unclear = entries[name]?.takeIf { it.isUnclear && manga != null },
                        )
                    },
                )
            }
        }
    }

    /**
     * Whose row each of [names] in a folder is in, by its [entries]; [mangas]: the series whose title gives it, those of the
     * library first. An unclear one is in that of the first it may be. One nobody has is the only series', else in the row
     * of null, and so are those of a series the folder isn't named for. None that is one of [hidden]'s, nor in a folder
     * with one any that isn't known to be another's.
     */
    private suspend fun rowsOf(
        names: List<String>,
        mangas: List<Manga>,
        entries: FolderFiles,
        hidden: Set<SeriesKey>,
    ): Map<Manga?, List<String>> {
        val byKey = mangas.associateBy(SeriesKey::of)
        val hasHidden = byKey.keys.any { it in hidden }
        val rows = LinkedHashMap<Manga?, MutableList<String>>()
        names.forEach { name ->
            val entry = entries[name]
            val of = entry?.chapter?.of
            if (of in hidden || (hasHidden && of !in byKey)) return@forEach
            val key = when {
                of != null -> of

                entry?.isUnclear == true && mangas.size > 1 -> {
                    val near = chapterFiles.near(mangas.first(), name.withoutCbz).mapTo(HashSet()) { it.of }
                    byKey.keys.find { it in near } ?: byKey.keys.first()
                }

                else -> byKey.keys.singleOrNull()
            }
            rows.getOrPut(byKey[key], ::ArrayList) += name
        }
        return rows
    }

    /** A series of the database, and the [folder] its title names. */
    private class Owner(val id: Long, val key: SeriesKey, val folder: String, val isFavorite: Boolean)

    /** Of the series [ids], wherever they are: one that went to another source may have left files behind. */
    private suspend fun keysOf(ids: Set<Long>): Set<SeriesKey> = ids.chunked(500).flatMapTo(HashSet()) { some ->
        db.query(
            "SELECT source_id, remote_url FROM manga WHERE id IN (${some.joinToString { "?" }})",
            *some.toTypedArray(),
        ) { SeriesKey(getLong(0)!!, getString(1)!!) }
    }

    /** The database series of [sourceIds]. */
    private suspend fun ownersOf(sourceIds: Set<Long>): List<Owner> {
        if (sourceIds.isEmpty()) return emptyList()
        return db.query(
            "SELECT id, source_id, remote_url, remote_title, user_favorite_at IS NOT NULL FROM manga " +
                "WHERE source_id IN (${sourceIds.joinToString { "?" }})",
            *sourceIds.toTypedArray(),
        ) {
            Owner(
                id = getLong(0)!!,
                key = SeriesKey(getLong(1)!!, getString(2)!!),
                folder = provider.getMangaDirName(getString(3)!!).lowercase(),
                isFavorite = getLong(4) == 1L,
            )
        }
    }
}
