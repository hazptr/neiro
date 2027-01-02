package neiro.downloads

import neiro.library.SeriesKey

/** What is wanted of the files in a download folder. Whose they are, and so which it gets, [Taken] says. */
sealed interface Wanted {

    /**
     * All that is [series]', or with null what is no series': of what nobody knows to be its only that in [listed], what
     * the user was shown, unless that is null.
     */
    class All(val series: SeriesKey?, listed: Collection<String>? = null) : Wanted {
        internal val keys = listed?.keys
    }

    /** The [files] he picked one by one in the list of [series], or of what is no series'. An unclear one too. */
    class Picked(val series: SeriesKey?, files: Collection<String>) : Wanted {
        internal val keys = files.keys
    }

    /** The [files] found for some chapters of [series]. */
    class OfChapters(val series: SeriesKey, files: Collection<String>) : Wanted {
        internal val keys = files.keys
    }

    /** What comes along as [series] gets another folder; [sharing]: the series whose titles name this one. */
    class Leaving(val series: SeriesKey, val sharing: Set<SeriesKey>) : Wanted
}

/**
 * The [files] of the [folder] ([DownloadIndex.folderKey]) that may be deleted or moved. Only [FolderFiles] makes one, from
 * all series that may have files there, and whatever takes a file away wants one.
 */
class Taken internal constructor(
    val folder: String,
    val files: List<String>,
    /** They are all there is, and no other series may have any: the folder may go or be renamed as it is. */
    val isFolder: Boolean,
) {
    private val keys = files.keys

    operator fun contains(name: String): Boolean = name.key in keys

    /** Whether [names], all that the folder has now, are of these. */
    fun isAllOf(names: Collection<String>): Boolean = names.isNotEmpty() && names.all { it in this }
}

private val Collection<String>.keys: Set<String> get() = mapTo(HashSet()) { it.key }
