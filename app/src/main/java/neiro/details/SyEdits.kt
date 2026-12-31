package neiro.details

import eu.kanade.tachiyomi.data.backup.models.BackupManga
import tachiyomi.domain.manga.model.MangaStatus

/**
 * The edits of a series as TachiyomiSY and Komikku have them in their backups, `custom…` in [BackupManga]: a value each,
 * null or 0 for none, and a list of tags in the place of the source's. They show a blank text as Neiro does.
 */
internal object SyEdits {

    /** The statuses they know. */
    private val STATUSES = MangaStatus.Ongoing.code..MangaStatus.OnHiatus.code

    /** Null when [backup] has none. */
    fun read(backup: BackupManga): SeriesEdits? = with(backup) {
        SeriesEdits(
            title = customTitle?.let { Edit(it) },
            author = customAuthor?.let { Edit(it) },
            artist = customArtist?.let { Edit(it) },
            description = customDescription?.let { Edit(it) },
            status = customStatus.takeIf { it in STATUSES }?.let { Edit(MangaStatus.fromCode(it)) },
            genre = customGenre?.let { tags -> ListEdit(tags.map { Edit(it) }, onlyMine = true) } ?: ListEdit(),
            cover = customThumbnailUrl?.let { Edit(it) },
        ).takeUnless { it.isEmpty }
    }

    /** Puts of the [encoded] edits into [backup], whose own fields say what the source does, what these apps can edit. */
    fun write(encoded: String, backup: BackupManga) {
        val edits = try {
            SeriesEdits.decoded(encoded)
        } catch (_: IllegalArgumentException) {
            return
        }
        backup.customTitle = edits.title?.value
        backup.customAuthor = edits.author?.value
        backup.customArtist = edits.artist?.value
        backup.customDescription = edits.description?.value
        backup.customStatus = edits.status?.value?.code?.takeIf { it in STATUSES } ?: 0
        // Theirs have no way to say "none"
        backup.customGenre = tags(backup.genre, edits.genre)?.ifEmpty { null }
        backup.customThumbnailUrl = edits.cover?.value
    }

    private fun tags(given: List<String>, edit: ListEdit<String>): List<String>? = when {
        edit == ListEdit<String>() -> null

        // In the order they came
        edit.onlyMine -> ListField.Genre.shown(emptyList(), edit)

        else -> ListField.Genre.shown(given, edit)
    }
}
