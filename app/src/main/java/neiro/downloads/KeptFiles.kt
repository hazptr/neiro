package neiro.downloads

import android.content.ContentResolver
import android.content.Context
import com.hippo.unifile.UniFile
import dev.zacsweers.metro.Inject
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.data.download.Downloader
import logcat.LogPriority
import neiro.library.SeriesKey
import neiro.migration.SafStorage
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.model.Chapter
import java.util.TreeMap

/**
 * Which file in a series' download folder belongs to which of its chapters, from one look at the folder or at the
 * download index's names: the one answer the chapter refresh and the index rebuild (index), the reader, deletes and
 * migration (folder) share. [stored] gives the entry for a name in any case, as the entry is named, or null.
 *
 * A file the [DownloadIndex] knows ([files], the folder's entries; [series] is theirs) is the chapter's it says, and
 * nobody's when it is unclear. The rest is for those it doesn't know:
 *
 * A listed chapter ([listed]: the rows the source lists, as their downloads are named now) has the file Mihon's lookup
 * finds (its first valid name there, [mihonFile]), unless that file is a kept row's. A kept row ([kept]: rows the
 * source doesn't list, each with its record, null for one dropped just now) has:
 * - just dropped: the first of its names, own names first ([ownNamesFirst]), that no listed chapter finds;
 * - under its own name: only an own name ([ownNames]), so a file a later chapter of the same name downloads is never
 *   taken;
 * - rename pending: as just dropped, else the file under a shared name, unless a listed chapter finding it is the same
 *   chapter again ([ChapterIdentity.same]); a listed chapter can't have downloaded under a name that was taken;
 * - its file named in its record ([KeptRow.file]): that file, else as above.
 *
 * Two kept rows on one file: it is the one whose names fit it best ([owns]), else the lower id; the other has none.
 */
internal class KeptFiles(
    listed: List<Chapter>,
    kept: Map<Chapter, KeptRow?>,
    private val provider: DownloadProvider,
    private val files: FolderFiles,
    private val series: SeriesKey,
    private val stored: (String) -> String?,
) {
    private val keptUrls = kept.keys.mapTo(HashSet()) { it.url }

    private val listedByName: Map<String, List<Chapter>> by lazy {
        val map = TreeMap<String, MutableList<Chapter>>(String.CASE_INSENSITIVE_ORDER)
        listed.forEach { chapter ->
            provider.validNames(chapter).forEach { name -> map.getOrPut(name) { mutableListOf() }.add(chapter) }
        }
        map
    }

    /** Each kept row's file by its URL. */
    private val keptFiles: Map<String, String>

    /** The kept row of each kept file, by name in any case. */
    private val keptByFile = TreeMap<String, Chapter>(String.CASE_INSENSITIVE_ORDER)

    init {
        keptFiles = kept.entries
            .mapNotNull { (chapter, row) -> resolve(chapter, row)?.let { chapter to it } }
            .groupBy { (_, file) -> file.lowercase() }
            .values
            .associate { rows ->
                val (chapter, file) = rows.minWith(compareBy({ (c, file) -> owns(c, file) }, { (c, _) -> c.id }))
                keptByFile[file] = chapter
                chapter.url to file
            }
    }

    /** Whether the series folder has no kept file. */
    val noneKept: Boolean get() = keptByFile.isEmpty()

    /** [chapter]'s file, as above; null when it has none. */
    fun fileOf(chapter: Chapter): String? =
        if (chapter.url in keptUrls) keptFiles[chapter.url] else mihonFile(chapter)?.takeUnless(::isKept)

    /** All of [chapter]'s files: more than one only as the index says. */
    fun filesOf(chapter: Chapter): List<String> =
        files.of(chapter.url, series).ifEmpty { listOfNotNull(fileOf(chapter)) }

    /** Whether the file [name] is a kept row's. */
    fun isKept(name: String?): Boolean = name != null && name in keptByFile

    /** [chapter]'s file as Mihon's lookup finds it, kept or not. */
    fun mihonFile(chapter: Chapter): String? =
        known(chapter) ?: provider.validNames(chapter).firstNotNullOfOrNull(::find)

    /** [chapter]'s file by the index. */
    private fun known(chapter: Chapter): String? =
        files.of(chapter.url, series).firstNotNullOfOrNull { stored(it) ?: stored("$it.cbz") }

    /** The file [name] when nothing is known of it. */
    private fun find(name: String): String? = stored(name)?.takeIf { files[it] == null }

    /**
     * Of [found], which another lookup (migration's) gives as [chapter]'s files: for a kept row only its file, for any
     * other chapter all but kept rows' files.
     */
    fun <T> files(chapter: Chapter, found: List<T>, name: (T) -> String?): List<T> = when {
        chapter.url in keptUrls -> found.filter { name(it)?.equals(keptFiles[chapter.url], ignoreCase = true) == true }
        noneKept -> found
        else -> found.filterNot { isKept(name(it)) }
    }

    private fun listedFinding(name: String): List<Chapter> =
        listedByName[name].orEmpty().filter { mihonFile(it).equals(name, ignoreCase = true) }

    private fun resolve(chapter: Chapter, row: KeptRow?): String? = known(chapter) ?: row?.file?.let(::find) ?: when {
        row == null -> unclaimed(chapter)

        !row.pending -> provider.ownNames(chapter).firstNotNullOfOrNull(::find)

        else -> unclaimed(chapter) ?: provider.ownNamesFirst(chapter).firstNotNullOfOrNull(::find)
            ?.takeIf { file -> listedFinding(file).none { ChapterIdentity.same(chapter, it) } }
    }

    /** [chapter]'s first file by [ownNamesFirst] that no listed chapter finds. */
    private fun unclaimed(chapter: Chapter): String? = provider.ownNamesFirst(chapter).firstNotNullOfOrNull { name ->
        find(name)?.takeIf { listedFinding(it).isEmpty() }
    }

    /**
     * How well [file]'s name says it is [chapter]'s download, lower is better: the position of the name among the
     * chapter's valid names, matched exactly before any case.
     */
    private fun owns(chapter: Chapter, file: String): Int {
        val names = provider.validNames(chapter)
        val exact = names.indexOf(file)
        if (exact >= 0) return exact
        val anyCase = names.indexOfFirst { it.equals(file, ignoreCase = true) }
        return if (anyCase >= 0) names.size + anyCase else Int.MAX_VALUE
    }
}

/** The series' download folder as listed once (reader, deletes), its entries by name in any case. */
internal class SeriesFolder private constructor(val dir: UniFile, private val entries: Map<String, UniFile>) {
    private val tree = dir.uri.scheme == ContentResolver.SCHEME_CONTENT

    /** A plain folder's listing can leave out files another app wrote, so those are looked up by name. */
    fun find(name: String): UniFile? = entries[name] ?: if (tree) null else dir.findFile(name)

    /** What is there of the file [name] of the index, which has it without `.cbz`: a folder, an archive or both. */
    fun all(name: String): List<UniFile> = listOfNotNull(find(name), find("$name.cbz"))

    /** What may be a chapter's file, by name. */
    val names: Set<String> get() = entries.keys.filterNotTo(HashSet()) {
        it.startsWith('.') || it.endsWith(Downloader.TMP_DIR_SUFFIX)
    }

    /** [find]'s entry name, for [KeptFiles]. */
    fun nameOf(name: String): String? = find(name)?.name

    /** The resolver over this folder as it is now. */
    fun keptFiles(
        listed: List<Chapter>,
        kept: Map<Chapter, KeptRow?>,
        provider: DownloadProvider,
        files: FolderFiles,
        series: SeriesKey,
    ) = KeptFiles(listed, kept, provider, files, series, ::nameOf)

    companion object {
        /** Null when the folder can't be read or listed. */
        fun of(dir: UniFile): SeriesFolder? {
            if (!dir.exists() || !dir.canRead()) return null
            val files = dir.listed() ?: return null
            val entries = TreeMap<String, UniFile>(String.CASE_INSENSITIVE_ORDER)
            files.forEach { file -> file.name?.let { entries[it] = file } }
            return SeriesFolder(dir, entries)
        }
    }
}

/** Tells an empty folder from one whose listing failed, for which [UniFile.listFiles] has no files either. */
@Inject
class FolderListing(context: Context) {
    private val storage = SafStorage(context, root = { null })

    fun isEmpty(folder: UniFile): Boolean =
        (storage.list(folder.uri.toString()) as? Listing.Listed)?.nodes?.isEmpty() == true
}

/**
 * What is in this folder, null when that couldn't be read. In place of [UniFile.listFiles] wherever something is deleted, or
 * taken for gone, by what isn't there.
 */
internal fun UniFile.listed(): List<UniFile>? =
    listFiles()?.toList()?.takeIf { it.isNotEmpty() || NotOnSource.graph().folderListing.isEmpty(this) }

/**
 * Renames this file in its folder to [name], the one rename of a download in place (chapter refresh, migration). False
 * when it couldn't, also when the storage gave it another name (a storage provider renames onto a taken name as
 * "name (1)"), which is undone.
 */
internal fun UniFile.renameExactly(name: String): Boolean {
    val before = this.name
    if (renameTo(name) && this.name == name) return true
    if (before != null && this.name != before && !renameTo(before)) {
        logcat(LogPriority.ERROR) { "Download renamed to ${this.name}, not $name" }
    }
    return false
}

/** [names] as a [KeptFiles] lookup: the entry of a name in any case. */
internal fun nameLookup(names: Collection<String>): (String) -> String? {
    val byName = TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER)
    names.forEach { byName.putIfAbsent(it, it) }
    return byName::get
}

/** [chapter]'s valid download names, as Mihon looks them up. */
internal fun DownloadProvider.validNames(chapter: Chapter): List<String> =
    getValidChapterDirNames(chapter.name, chapter.scanlator, chapter.url)

/** The name Mihon gives [chapter]'s download now (its first valid name), `.cbz` added for a [cbz] file. */
internal fun DownloadProvider.fileName(chapter: Chapter, cbz: Boolean): String =
    validNames(chapter).first().withCbz(cbz)

/** The name only [chapter]'s URL gives its download (chapter name hashing on), `.cbz` added for a [cbz] file. */
internal fun DownloadProvider.ownFileName(chapter: Chapter, cbz: Boolean, disallowNonAscii: Boolean): String =
    getChapterDirName(chapter.name, chapter.scanlator, chapter.url, disallowNonAscii, true).withCbz(cbz)

internal fun String.withCbz(cbz: Boolean) = if (cbz) "$this.cbz" else this

/** Whether the entry [name] is a cbz file. */
internal val String.isCbz: Boolean get() = endsWith(".cbz", ignoreCase = true)

/** The names [chapter]'s download may have that no other URL gives (chapter name hashing), the current one first. */
internal fun DownloadProvider.ownNames(chapter: Chapter): List<String> {
    // The names another URL gives too are the ones without the URL's hash
    val shared = validNames(chapter.copy(url = chapter.url + "#")).toHashSet()
    return validNames(chapter).filter { it !in shared }
}

/** [chapter]'s valid download names, [ownNames] first. */
internal fun DownloadProvider.ownNamesFirst(chapter: Chapter): List<String> {
    val own = ownNames(chapter)
    return own + validNames(chapter).filter { it !in own }
}
