package neiro.thumbnails

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.preference.PreferenceManager
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.data.coil.ChapterThumbnailImage
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withContext
import mihon.core.metro.metroGraph
import neiro.series.SeriesKey
import neiro.series.SeriesSettings
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ChapterThumbnail
import tachiyomi.domain.manga.model.Manga
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * Whether a title's chapters show their thumbnails: the title's own choice, else the global default (on), for
 * every title, in the library or not. Mihon's per-title flag and default aren't read.
 *
 * A title keeps a choice only while it differs from the default. When the default changes, library titles keep
 * what they show unless "apply to existing" is ticked (as with Mihon's chapter settings), so a library title
 * without a choice gets one pinning the old default; titles outside the library without a choice follow the new
 * default.
 *
 * The default is an app preference; each title's choice is one of its [SeriesSettings], so it goes with the title.
 */
@SingleIn(AppScope::class)
class ChapterThumbnailPreferences internal constructor(
    private val preferences: SharedPreferences,
    private val seriesSettings: SeriesSettings,
) {

    /** The app preferences Mihon's [PreferenceStore] reads, so its preferences hear of a [SharedPreferences] commit. */
    @Inject
    constructor(context: Context, seriesSettings: SeriesSettings) : this(
        PreferenceManager.getDefaultSharedPreferences(context),
        seriesSettings,
    )

    val shownByDefault: Preference<Boolean> = AndroidPreferenceStore(preferences).getBoolean(DEFAULT_KEY, true)

    /** The title's own choice, [ChapterThumbnails.SHOWN] or [ChapterThumbnails.HIDDEN]; empty for the default. */
    fun title(manga: Manga): Preference<String> = seriesSettings.preference(
        manga,
        SeriesSettings.CHAPTER_THUMBNAILS,
        default = "",
        encode = { it.ifEmpty { null } },
        decode = { it },
    )

    fun isShown(manga: Manga): Boolean = ChapterThumbnails.shown(title(manga).get(), shownByDefault.get())

    fun shownChanges(manga: Manga): Flow<Boolean> =
        combine(title(manga).changes(), shownByDefault.changes(), ChapterThumbnails::shown)

    /** The chapter settings' check box. A choice equal to the default is not kept, so the title follows it. */
    fun setShown(manga: Manga, shown: Boolean) {
        title(manga).set(ChapterThumbnails.choiceFor(shown, shownByDefault.get()))
    }

    /** The chapter settings' Reset: the title follows the default again. */
    fun reset(manga: Manga) = title(manga).delete()

    /**
     * The chapter settings' "Set as default": the title's state becomes the default. With [applyToExisting] every
     * library title follows it (their choices go); without, library titles keep what they show now. The choices and
     * the default change together, in one transaction, even when the caller is cancelled meanwhile: the default is
     * committed to disk as the transaction's last step, and a failed commit rolls the transaction back. When that
     * fails (logged by [SeriesSettings]), neither changes.
     */
    suspend fun setAsDefault(manga: Manga, applyToExisting: Boolean) {
        val oldDefault = shownByDefault.get()
        val newDefault = isShown(manga)
        val (source, url) = SeriesKey.of(manga)
        val name = SeriesSettings.CHAPTER_THUMBNAILS
        var defaultSet = false
        withContext(NonCancellable) {
            try {
                seriesSettings.update { db ->
                    db.execute(DELETE_TITLE, name, source, url)
                    if (applyToExisting) {
                        db.execute(DELETE_LIBRARY, name)
                    } else if (oldDefault != newDefault) {
                        db.execute(PIN_LIBRARY, name, ChapterThumbnails.choiceFor(oldDefault, newDefault), source, url)
                    }
                    // Choices that now equal the default go, so those titles follow it
                    db.execute(DELETE_FOLLOWING, name, ChapterThumbnails.choiceFor(!newDefault, newDefault))
                    // Last and on disk before the commit, so a kill can't keep one without the other
                    defaultSet = true
                    check(preferences.edit().putBoolean(DEFAULT_KEY, newDefault).commit()) {
                        "Chapter thumbnails: the default wasn't written"
                    }
                }
            } catch (_: Exception) {
                // The transaction rolled back; a failed commit still changed the value in memory
                if (defaultSet) shownByDefault.set(oldDefault)
            }
        }
    }

    companion object {
        const val DEFAULT_KEY = "pref_neiro_chapter_thumbnails"

        /** A title's choice as older builds kept it in the app preferences, followed by `<source>_<url>`. */
        const val TITLE_PREFIX = "neiro_chapter_thumbnails_"

        private const val DELETE_TITLE =
            "DELETE FROM neiro_series_setting WHERE name = ? AND source_id = ? AND url = ?"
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

        /** Every choice but the one that differs from the default. */
        private const val DELETE_FOLLOWING = "DELETE FROM neiro_series_setting WHERE name = ? AND value <> ?"

        /** For Mihon code without a context (the series view model, the screen's callbacks). */
        val instance: ChapterThumbnailPreferences by lazy {
            Injekt.get<Application>().metroGraph<ChapterThumbnailsGraph>().chapterThumbnailPreferences
        }
    }
}

@ContributesTo(AppScope::class)
interface ChapterThumbnailsGraph {
    val chapterThumbnailPreferences: ChapterThumbnailPreferences
}

/** The rules, kept pure for tests. */
object ChapterThumbnails {
    const val SHOWN = "shown"
    const val HIDDEN = "hidden"

    fun shown(titleChoice: String, default: Boolean): Boolean = when (titleChoice) {
        SHOWN -> true
        HIDDEN -> false
        else -> default
    }

    fun choiceFor(shown: Boolean, default: Boolean): String = when {
        shown == default -> ""
        shown -> SHOWN
        else -> HIDDEN
    }

    /** The image for a chapter row: none when thumbnails are off or the chapter has none (no cover fallback). */
    fun image(sourceId: Long, thumbnail: ChapterThumbnail?, shown: Boolean): ChapterThumbnailImage? =
        thumbnail?.takeIf { shown }?.let { ChapterThumbnailImage(sourceId, it.url) }
}

/** Whether the title's chapters show thumbnails, following both settings. */
@Composable
fun rememberChapterThumbnailsShown(manga: Manga?): Boolean {
    val context = LocalContext.current
    val preferences = remember { context.metroGraph<ChapterThumbnailsGraph>().chapterThumbnailPreferences }
    val key = manga?.let(SeriesKey::of)
    val flow = remember(key) { manga?.let(preferences::shownChanges) ?: flowOf(false) }
    val initial = remember(key) { manga != null && preferences.isShown(manga) }
    return flow.collectAsState(initial).value
}

/**
 * The chapter row's thumbnail (Mihon's `MangaChapterListItem` pads a row without one as usual); [shown] is read once
 * per screen with [rememberChapterThumbnailsShown].
 */
fun chapterThumbnail(manga: Manga, chapter: Chapter, shown: Boolean): Any? =
    ChapterThumbnails.image(manga.source, chapter.thumbnail, shown)

/** The chapter settings' check box (Mihon's per-title flag stays untouched). */
fun setChapterThumbnailsShown(manga: Manga, shown: Boolean) =
    ChapterThumbnailPreferences.instance.setShown(manga, shown)
