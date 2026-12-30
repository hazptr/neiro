package neiro.downloads

import android.content.ContentResolver
import android.content.Context
import com.hippo.unifile.UniFile
import dev.zacsweers.metro.Inject
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.data.download.Downloader
import logcat.LogPriority
import neiro.migration.SafStorage
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.model.Chapter
import java.util.TreeMap

/**
 * Which files nothing is known of are kept rows', by their names, for a look at a folder ([ChapterFiles]). [stored] gives
 * such a file for a name in any case, as it is written, or null.
 *
 * A listed chapter ([listed]: the rows the source lists that have no file yet, as their downloads are named now) has the
 * file Mihon's lookup finds (its first valid name there), unless that file is a kept row's. A kept row ([kept]: rows the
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
    private val stored: (String) -> String?,
) {
    private val listedByName: Map<String, List<Chapter>> by lazy {
        listed.groupBy { provider.validNames(it).firstNotNullOfOrNull(stored).orEmpty() }
    }

    /** Each kept row's file. */
    val files: Map<Chapter, String> = kept.entries
        .mapNotNull { (chapter, row) -> resolve(chapter, row)?.let { chapter to it } }
        .groupBy { (_, file) -> file }
        .values
        .associate { rows -> rows.minWith(compareBy({ (row, file) -> owns(row, file) }, { (row, _) -> row.id })) }

    private fun resolve(chapter: Chapter, row: KeptRow?): String? = row?.file?.let(stored) ?: when {
        row == null -> unclaimed(chapter)

        !row.pending -> provider.ownNames(chapter).firstNotNullOfOrNull(stored)

        else -> unclaimed(chapter) ?: provider.ownNamesFirst(chapter).firstNotNullOfOrNull(stored)
            ?.takeIf { file -> listedByName[file].orEmpty().none { ChapterIdentity.same(chapter, it) } }
    }

    /** [chapter]'s first file by [ownNamesFirst] that no listed chapter finds. */
    private fun unclaimed(chapter: Chapter): String? = provider.ownNamesFirst(chapter)
        .firstNotNullOfOrNull { name -> stored(name)?.takeIf { it !in listedByName } }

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

    /** What may be a chapter's file, by name; [others] are looked up where the listing can't tell. */
    fun names(others: () -> List<String> = ::emptyList): Set<String> =
        (entries.keys + if (tree) emptyList() else others().mapNotNull { dir.findFile(it)?.name })
            .filterNotTo(HashSet()) { it.startsWith('.') || it.endsWith(Downloader.TMP_DIR_SUFFIX) }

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

/** The name only [chapter]'s URL gives its download (chapter name hashing on), `.cbz` added for a [cbz] file. */
internal fun DownloadProvider.ownFileName(chapter: Chapter, cbz: Boolean): String =
    getChapterDirName(chapter.name, chapter.scanlator, chapter.url, enableChapterNameHash = true).withCbz(cbz)

internal fun String.withCbz(cbz: Boolean) = if (cbz) "$this.cbz" else this

/** Whether the entry [name] is a cbz file. */
internal val String.isCbz: Boolean get() = endsWith(".cbz", ignoreCase = true)

/** The names [chapter]'s download may have that no other URL gives (chapter name hashing), the current one first. */
internal fun DownloadProvider.ownNames(chapter: Chapter): List<String> {
    val hash = hash(chapter)
    return validNames(chapter).filter { it.withoutCbz.endsWith(hash) }
}

/** What only [chapter]'s URL adds to its download's name. */
internal fun DownloadProvider.hash(chapter: Chapter): String = ownFileName(chapter, cbz = false)
    .removePrefix(getChapterDirName(chapter.name, chapter.scanlator, chapter.url, enableChapterNameHash = false))

/** [chapter]'s valid download names, [ownNames] first. */
internal fun DownloadProvider.ownNamesFirst(chapter: Chapter): List<String> {
    val own = ownNames(chapter)
    return own + validNames(chapter).filter { it !in own }
}
