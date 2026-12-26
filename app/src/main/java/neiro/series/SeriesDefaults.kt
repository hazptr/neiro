package neiro.series

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import neiro.data.db.NeiroDb
import neiro.library.SeriesKey
import tachiyomi.domain.manga.model.Manga

/**
 * The chapter settings' "Set as default" for the series setting [name], a title's own choice over a default kept in
 * the app preferences. [manga]'s choice goes. With [applyToExisting] every library title's choice goes; without,
 * library titles without a choice get [pin] (the old default's choice; null when the default stays). Choices equal to
 * [newDefault] (the new default's choice) go, so those titles follow it. All changes together ([changeDefault]).
 */
internal suspend fun SeriesSettings.setChoiceAsDefault(
    manga: Manga,
    name: String,
    applyToExisting: Boolean,
    pin: String?,
    newDefault: String,
    commitDefault: () -> Boolean,
    restoreDefault: () -> Unit,
) = changeDefault(manga, name, applyToExisting, commitDefault, restoreDefault) { db ->
    if (!applyToExisting && pin != null) {
        val (source, url) = SeriesKey.of(manga)
        db.execute(PIN_LIBRARY, name, pin, source, url)
    }
    db.execute(DELETE_FOLLOWING, name, newDefault)
}

/**
 * Changes the default of the series setting [name] to what [manga] shows: its choice goes, with [applyToExisting] every
 * library title's too, and [settle] changes what else has to.
 *
 * The choices and the default change together, in one transaction, even when the caller is cancelled meanwhile:
 * [commitDefault] writes the default to disk as the transaction's last step, returning false when that failed, which
 * rolls the transaction back and calls [restoreDefault]. When the transaction fails (logged by [SeriesSettings]),
 * neither changes.
 */
internal suspend fun SeriesSettings.changeDefault(
    manga: Manga,
    name: String,
    applyToExisting: Boolean,
    commitDefault: () -> Boolean,
    restoreDefault: () -> Unit,
    settle: suspend (NeiroDb) -> Unit,
) {
    val (source, url) = SeriesKey.of(manga)
    var defaultSet = false
    withContext(NonCancellable) {
        try {
            update { db ->
                db.execute(DELETE_TITLE, name, source, url)
                if (applyToExisting) db.execute(DELETE_LIBRARY, name)
                settle(db)
                // Last and on disk before the commit, so a kill can't keep one without the other
                defaultSet = true
                check(commitDefault()) { "Series setting $name: the default wasn't written" }
            }
        } catch (_: Exception) {
            // The transaction rolled back; a failed commit still changed the value in memory
            if (defaultSet) restoreDefault()
        }
    }
}

private const val DELETE_TITLE = "DELETE FROM neiro_series_setting WHERE name = ? AND source_id = ? AND url = ?"

private const val DELETE_LIBRARY = """
    DELETE FROM neiro_series_setting WHERE name = ? AND EXISTS (
        SELECT 1 FROM manga
        WHERE manga.source_id = neiro_series_setting.source_id AND manga.remote_url = neiro_series_setting.url
            AND manga.user_favorite_at IS NOT NULL
    )
"""

/** Library titles without a choice, other than the one given, get the choice given. */
private const val PIN_LIBRARY = """
    INSERT OR IGNORE INTO neiro_series_setting(source_id, url, name, value)
    SELECT source_id, remote_url, ?, ? FROM manga
    WHERE user_favorite_at IS NOT NULL AND NOT (source_id = ? AND remote_url = ?)
"""

private const val DELETE_FOLLOWING = "DELETE FROM neiro_series_setting WHERE name = ? AND value = ?"
