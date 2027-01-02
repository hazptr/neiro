package neiro.migration

import eu.kanade.tachiyomi.util.lang.compareToCaseInsensitiveNaturalOrder
import neiro.downloads.withoutCbz
import neiro.preview.languageTag
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.service.ChapterRecognition
import java.security.MessageDigest

/**
 * Chapters made from download names, for downloads no chapter of the database finds (a folder whose source or series
 * the app doesn't know, a file no chapter names), so Move to… can treat them as a migration treats a series' downloads.
 * Pure.
 *
 * A name is `<groups>_<chapter name>` as the downloader names it (groups joined with ", "), plus `_<6 hex>` with
 * chapter name hashing or for a row's own name, plus `.cbz` for an archive. A name without `_` has no group. The
 * number and volume are read from all of the folder's names at once, as a chapter refresh reads a source's list.
 */
object FolderChapters {

    private val HASH = Regex("_[0-9a-f]{6}$")

    /** "Northwind Comics (EN)": a source folder's name with its language. Groups: name, language. */
    private val LANGUAGE = Regex("""^(.*\S)\s+\(([A-Za-z]{2,3}(?:-[A-Za-z0-9]{2,4})?)\)$""")

    /**
     * What rows from the source folder [sourceFolder] are labelled ("From <label>") and the language its chapters
     * stand in with: the folder's name, a trailing ` (XX)` language tag taken off as the language.
     */
    fun label(sourceFolder: String): Pair<String, String?> {
        val match = LANGUAGE.matchEntire(sourceFolder) ?: return sourceFolder to null
        return match.groupValues[1] to match.groupValues[2].lowercase()
    }

    /** A stable id for the source folder [sourceFolder], which tells its rows' URLs apart from other sources'. */
    fun sourceId(sourceFolder: String): Long {
        val digest = MessageDigest.getInstance("MD5").digest("neiro-folder/${sourceFolder.lowercase()}".toByteArray())
        return (0 until 8).fold(0L) { acc, i -> (acc shl 8) or (digest[i].toLong() and 0xff) } and Long.MAX_VALUE
    }

    /** [name]'s groups and chapter name, as the downloader joined them. */
    fun parts(name: String): Pair<List<String>, String> {
        val base = name.withoutCbz.replace(HASH, "")
        val split = base.indexOf('_')
        if (split <= 0 || split == base.lastIndex) return emptyList<String>() to base
        val groups = base.substring(0, split).split(", ").filter { it.isNotBlank() }
        return groups to base.substring(split + 1)
    }

    /**
     * Chapters for the entries [files] of a folder of series [title], each with its file: ids from [firstId] down
     * (negative, so none is a database row's), URL the file's name without `.cbz`, list order newest (highest in
     * natural order) first, language [language] where the folder names one.
     */
    fun chapters(
        title: String,
        files: Collection<String>,
        language: String?,
        firstId: Long = -2,
    ): Map<Chapter, String> {
        val ordered = files.sortedWith { a, b -> b.withoutCbz.compareToCaseInsensitiveNaturalOrder(a.withoutCbz) }
        val chapters = ordered.mapIndexed { index, file ->
            val (groups, name) = parts(file)
            Chapter.create().copy(
                id = firstId - index,
                url = file.withoutCbz,
                name = name,
                scanlators = groups,
                sourceOrder = index.toLong(),
                language = languageTag(language),
            )
        }
        val numbered = chapters.zip(ChapterRecognition.parseChapterNumbers(title, chapters)) { chapter, numbering ->
            chapter.copy(volume = numbering.volume, number = numbering.chapter)
        }
        return numbered.zip(ordered).toMap()
    }
}
