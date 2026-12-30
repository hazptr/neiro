package neiro.downloads

import com.hippo.unifile.UniFile
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.data.download.DownloadCache
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.source.Source
import neiro.data.db.NeiroDb
import neiro.library.SeriesKey
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager

@BindingContainer
@ContributesTo(AppScope::class)
object DownloadIndexBindings {

    @Provides
    @SingleIn(AppScope::class)
    fun providesDownloadIndex(db: NeiroDb): DownloadIndex = DownloadIndex(db)
}

/** The key of [manga]'s download folder in the [DownloadIndex]. */
internal fun DownloadProvider.folderKey(manga: Manga, source: Source): String =
    DownloadIndex.folderKey(getSourceDirName(source), getMangaDirName(manga.title))

/** As [DownloadProvider.folderKey], of the folder [series] in the source's folder [source]. */
internal fun folderKey(source: UniFile?, series: String?): String =
    DownloadIndex.folderKey(source?.name.orEmpty(), series.orEmpty())

internal fun Manga.address(chapter: Chapter) = ChapterAddress(source, url, chapter.url)

/**
 * The files of the chapter at [url] among [stored], what the download cache has of the folder [folder]: by the
 * index, and by Mihon's names those nothing is known of.
 */
internal fun DownloadProvider.filesOf(
    name: String,
    scanlator: String?,
    url: String,
    folder: String?,
    stored: Set<String>,
): Set<String> = neiroIndex.folder(folder.orEmpty())
    .of(url, stored) { getValidChapterDirNames(name, scanlator, url) }

internal fun DownloadProvider.filesOf(chapter: Chapter, folder: String?, stored: Set<String>) =
    filesOf(chapter.name, chapter.scanlator, chapter.url, folder, stored)

/**
 * The names Mihon's lookup of a chapter's file tries: its files by the index ([DownloadIndex]), then those by its name
 * that nothing is known of.
 */
internal suspend fun namesOf(
    provider: DownloadProvider,
    source: Source,
    title: String,
    name: String,
    scanlator: String?,
    url: String,
): Sequence<String> {
    val index = provider.neiroIndex.also { it.load() }
    val files = index.folder(
        DownloadIndex.folderKey(provider.getSourceDirName(source), provider.getMangaDirName(title)),
    )
    val byName = provider.getValidChapterDirNames(name, scanlator, url).asSequence().filter { files[it] == null }
    return files.of(url).asSequence().flatMap { listOf(it, "$it.cbz") } + byName
}

/**
 * Whose the files in the download folders are, for the [DownloadIndex]: it tells the rules there which chapters a folder
 * may hold, and by which names.
 *
 * A folder may hold what the series of its title have at the sources of its name. Where some of them are in the library,
 * the others don't count: having looked at a series while browsing would make files of the one the user has unclear.
 */
@Inject
@SingleIn(AppScope::class)
class ChapterFiles(
    private val provider: DownloadProvider,
    private val cache: DownloadCache,
    private val sourceManager: SourceManager,
    private val chapterRepository: ChapterRepository,
    private val kept: KeptChapters,
    private val db: NeiroDb,
    preferenceStore: PreferenceStore,
) {
    private val index get() = provider.neiroIndex

    /** Whether every folder was looked at once. */
    private val isLookedAt = preferenceStore.getBoolean(Preference.appStateKey("neiro_downloads_looked_at"), false)

    /** A series that may have files in a folder. */
    private class Owner(val id: Long, val key: SeriesKey, val isInLibrary: Boolean)

    /** The entries of [manga]'s folder, after a look at the files the download cache has there. */
    suspend fun of(manga: Manga): FolderFiles = look(manga, cache.chapterDirNames(manga.title, manga.source).orEmpty())

    /** As [of], [names] being the files there. */
    suspend fun look(manga: Manga, names: Set<String>): FolderFiles {
        index.load()
        val key = provider.folderKey(manga, sourceManager.getOrStub(manga.source))
        if (index.folder(key).unknown(names).isNotEmpty()) look(key, names, ownersOf(setOf(key), manga)[key].orEmpty())
        return index.folder(key)
    }

    /**
     * Looks at the folders of the download cache with files nothing is known of. One stopped on the way goes on from there
     * the next time, as each folder is written by itself.
     */
    suspend fun lookAtAll() {
        index.load()
        val folders = HashMap<String, Set<String>>()
        cache.folders().forEach { (id, series) ->
            val source = provider.getSourceDirName(sourceManager.getOrStub(id))
            series.forEach { (name, files) -> folders[DownloadIndex.folderKey(source, name)] = files }
        }
        val unknown = folders.filter { (key, names) -> index.folder(key).unknown(names).isNotEmpty() }
        val owners = ownersOf(unknown.keys)
        unknown.forEach { (key, names) -> look(key, names, owners[key].orEmpty()) }
        if (cache.rootListed) isLookedAt.set(true)
    }

    /**
     * Builds the download cache again unless every folder was looked at once, which comes with it: in the background,
     * after a start. What the cache kept from before doesn't know the folders' keys.
     */
    suspend fun goOnLooking() {
        if (!isLookedAt.get()) cache.awaitIndex()
        if (!isLookedAt.get()) cache.invalidateCache()
    }

    /**
     * Gives the files [names] of the folder [key] that nothing is known of to the chapters of [owners] they are named
     * for, those of rows that aren't on the source by [KeptFiles].
     */
    private suspend fun look(key: String, names: Set<String>, owners: List<Owner>) {
        val files = index.folder(key)
        index.fill(key, byName(files.unknown(names), files, owners))
    }

    /** Whose the files [unknown] are by their names, null for those of several, where the rest are [files]. */
    private suspend fun byName(
        unknown: Set<String>,
        files: FolderFiles,
        owners: List<Owner>,
    ): Map<String, ChapterAddress?> {
        val found = HashMap<String, ChapterAddress?>()
        val candidates = owners.flatMap { owner ->
            val chapters = chapterRepository.getChapterByMangaId(owner.id)
            val records = kept.of(owner.key).filterValues { it.hidden == null }
            val (gone, listed) = chapters.partition { it.url in records }
            if (gone.isNotEmpty()) {
                val rows = gone.associateWith { records[it.url] }
                val theirs = KeptFiles(listed, rows, provider, files, owner.key, nameLookup(unknown))
                gone.forEach { row -> theirs.fileOf(row)?.let { found[it] = owner.key.address(row) } }
            }
            listed.map { candidate(owner.key, it) }
        }
        DownloadIndex.match(unknown - found.keys, candidates).forEach { (name, chapters) ->
            if (chapters.isNotEmpty()) found[name] = chapters.singleOrNull()
        }
        return found
    }

    /** The files of each of [mangas], by id, whose names say something else than the index does, for a backup. */
    suspend fun exceptions(mangas: List<Manga>): Map<Long, List<BackupFile>> {
        index.load()
        val keys = mangas.associateWith { provider.folderKey(it, sourceManager.getOrStub(it.source)) }
            .filterValues { !index.folder(it).isEmpty }
        val owners = ownersOf(keys.values.toSet())
        val others = keys.values.distinct().associateWith { key ->
            val files = index.folder(key)
            val byName = byName(files.all.mapTo(HashSet()) { it.name }, FolderFiles.NONE, owners[key].orEmpty())
            files.all.filter { it.name !in byName || byName[it.name] != it.chapter }
        }
        return keys.entries.associate { (manga, key) ->
            val series = SeriesKey.of(manga)
            manga.id to others.getValue(key).filter { index.folder(key).isOpenTo(it.name, series) }
                .map { BackupFile(it.name, it.chapter?.chapter) }
        }
    }

    /** Says whose the [files] of [manga]'s folder are by a backup, unless that is known here. */
    suspend fun restore(manga: Manga, files: List<BackupFile>) {
        index.load()
        val key = provider.folderKey(manga, sourceManager.getOrStub(manga.source))
        val known = index.folder(key)
        val series = SeriesKey.of(manga)
        index.change(
            key,
            put = files.filter { known[it.name]?.chapter == null }.associate { file ->
                file.name to file.chapter?.let { ChapterAddress(series.source, series.url, it) }
            },
        )
    }

    /**
     * The files of each of [chapters] of [manga] in its folder [dir], by a look at the storage; null when it was to be
     * listed and couldn't be.
     */
    suspend fun find(
        manga: Manga,
        source: Source,
        chapters: List<Chapter>,
        dir: UniFile,
    ): Map<Chapter, List<UniFile>>? {
        // Few are asked for by name, as listing a folder takes long
        val folder = if (chapters.size < LIST_FROM) null else SeriesFolder.of(dir) ?: return null
        val find = if (folder != null) folder::find else dir::findFile
        index.load()
        val key = provider.folderKey(manga, source)
        val found = chapters.flatMap { chapter ->
            index.folder(key).of(chapter.url).flatMap { listOfNotNull(find(it), find("$it.cbz")) }
                .ifEmpty { provider.validNames(chapter).mapNotNull(find) }
        }.distinctBy { it.uri }
        if (found.isEmpty()) return emptyMap()
        // Asked once each: a file may have to look it up
        val byName = found.groupBy { it.name.orEmpty() }
        val names = byName.keys
        val files = look(manga, names)
        // What waited to be deleted while its series moved to another address has the old one
        val series = db.query("SELECT source_id, remote_url FROM manga WHERE id = ?", manga.id) {
            SeriesKey(getLong(0)!!, getString(1)!!)
        } + SeriesKey.of(manga)
        return chapters.associateWith { chapter ->
            val theirs = files.of(chapter.url, names) { provider.validNames(chapter).toList() }
                .filter { name -> series.any { files.isOpenTo(name, it) } }
            theirs.flatMap(byName::getValue)
        }.filterValues { it.isNotEmpty() }
    }

    /** The ids of those of [chapters] of [manga] that have a download, by a look at the storage. */
    suspend fun stored(manga: Manga, source: Source, chapters: List<Chapter>): Set<Long> {
        val dir = provider.findMangaDir(manga.title, source) ?: return emptySet()
        return find(manga, source, chapters, dir).orEmpty().keys.mapTo(HashSet()) { it.id }
    }

    /**
     * The name, without `.cbz`, that [download] gets in its series' folder [dir]. It is the chapter's in the index from now
     * on, so a download that ends with the app is known. One begun before keeps its name.
     */
    suspend fun expect(download: Download, dir: UniFile): String {
        val manga = download.manga
        val chapter = download.chapter
        val names = provider.validNames(chapter)
        // One put there by hand isn't known yet
        val known = look(manga, names.mapNotNullTo(HashSet()) { dir.findFile(it)?.name })
        val begun = known.of(chapter.url, SeriesKey.of(manga)).firstOrNull { it in names }
        if (begun != null) return begun
        return namer(manga)(chapter, null).also {
            index.change(provider.folderKey(manga, download.source), mapOf(it to manga.address(chapter)))
        }
    }

    /**
     * Gives the name, without `.cbz`, for a new file of one of [manga]'s chapters, or for the file of the second, which it
     * was until now ([DownloadIndex.nameFor]).
     */
    suspend fun namer(manga: Manga): (Chapter, was: Chapter?) -> String {
        val files = of(manga)
        val key = provider.folderKey(manga, sourceManager.getOrStub(manga.source))
        val series = SeriesKey.of(manga)
        val chapters = ownersOf(setOf(key), manga)[key].orEmpty()
            .flatMap { owner -> chapterRepository.getChapterByMangaId(owner.id).map { owner.key to it } }
            .groupBy { (_, chapter) -> chapter.letters }
        return namer@{ chapter, was ->
            val name = provider.getChapterDirName(chapter.name, chapter.scanlator, chapter.url)
            val candidate = candidate(series, chapter)
            val others = chapters[chapter.letters].orEmpty()
                .filterNot { (key, other) -> key == series && (other.url == chapter.url || other.url == was?.url) }
                .map { (key, other) -> candidate(key, other) }
            if (name in candidate.own) return@namer name
            DownloadIndex.nameFor(candidate, others, files, was?.let { series.address(it) })
        }
    }

    /** What two chapters have in common when one's file may be named as the other's. */
    private val Chapter.letters: String
        get() = "${scanlator.orEmpty()}$name".filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' }.lowercase()

    /** Whether the folder of [manga] has, or may have, files of another series. */
    suspend fun isShared(manga: Manga): Boolean {
        val key = provider.folderKey(manga, sourceManager.getOrStub(manga.source))
        val own = SeriesKey.of(manga)
        val stored = cache.chapterDirNames(manga.title, manga.source).orEmpty()
        val files = of(manga)
        return stored.any { !files.isOpenTo(it, own) } ||
            ownersOf(setOf(key), manga)[key].orEmpty().any { it.key != own }
    }

    /** The series each of the folders [keys] may hold files of, and [manga] in any case. */
    private suspend fun ownersOf(keys: Set<String>, manga: Manga? = null): Map<String, List<Owner>> {
        if (keys.isEmpty()) return emptyMap()
        val names = db.query("SELECT DISTINCT source_id FROM manga") { getLong(0)!! }
            .associateWith { provider.getSourceDirName(sourceManager.getOrStub(it)) }
            .filterValues { name -> keys.any { it.startsWith("$name/", ignoreCase = true) } }
        // As after a rename its row has the new title already
        val titles = manga?.let { mapOf(it.id to it.title) }.orEmpty()
        return db.query(
            """
            SELECT id, source_id, remote_url, remote_title, user_favorite_at IS NOT NULL FROM manga
            WHERE source_id IN (${names.keys.joinToString { "?" }})
            """.trimIndent(),
            *names.keys.toTypedArray(),
        ) {
            val source = getLong(1)!!
            val id = getLong(0)!!
            val title = titles[id] ?: getString(3)!!
            DownloadIndex.folderKey(names.getValue(source), provider.getMangaDirName(title)) to
                Owner(id, SeriesKey(source, getString(2)!!), getLong(4) == 1L)
        }.filter { it.first in keys }.groupBy({ it.first }, { it.second }).mapValues { (_, all) ->
            all.filter { it.isInLibrary || it.id == manga?.id }.ifEmpty { all }
        }
    }

    private fun SeriesKey.address(chapter: Chapter) = ChapterAddress(source, url, chapter.url)

    /** [chapter] of the series [key] with the names its file may have, first the one it gets now. */
    private fun candidate(key: SeriesKey, chapter: Chapter): DownloadCandidate {
        val named = provider.getChapterDirName(
            chapter.name,
            chapter.scanlator,
            chapter.url,
            enableChapterNameHash = true,
        )
        val hash = named.takeLast(HASH_LENGTH)
        val (own, shared) = provider.validNames(chapter).mapTo(LinkedHashSet()) { it.withoutCbz }
            .partition { it.endsWith(hash) }
        return DownloadCandidate(key.address(chapter), (listOf(named) + own).distinct(), shared)
    }

    private companion object {
        const val HASH_LENGTH = "_123456".length

        /** From as many chapters on a folder is listed instead. */
        const val LIST_FROM = 10
    }
}
