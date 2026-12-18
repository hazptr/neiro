package neiro.thumbnails

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.data.coil.ChapterThumbnailImage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import mihon.core.metro.metroGraph
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ChapterThumbnail
import tachiyomi.domain.manga.interactor.GetFavorites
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
 * Kept in the app's preference store, so backups carry it with the app settings. A title's key is its source id
 * and URL, so it still matches after a restore into another install.
 */
@Inject
@SingleIn(AppScope::class)
class ChapterThumbnailPreferences(
    private val preferenceStore: PreferenceStore,
    private val getFavorites: GetFavorites,
) {

    val shownByDefault: Preference<Boolean> = preferenceStore.getBoolean(DEFAULT_KEY, true)

    /** The title's own choice, [ChapterThumbnails.SHOWN] or [ChapterThumbnails.HIDDEN]; empty for the default. */
    fun title(manga: Manga): Preference<String> = preferenceStore.getString(titleKey(manga), "")

    fun isShown(manga: Manga): Boolean = ChapterThumbnails.shown(title(manga).get(), shownByDefault.get())

    fun shownChanges(manga: Manga): Flow<Boolean> =
        combine(title(manga).changes(), shownByDefault.changes(), ChapterThumbnails::shown)

    /** The chapter settings' check box. A choice equal to the default is not kept, so the title follows it. */
    fun setShown(manga: Manga, shown: Boolean) {
        val choice = ChapterThumbnails.choiceFor(shown, shownByDefault.get())
        if (choice.isEmpty()) title(manga).delete() else title(manga).set(choice)
    }

    /** The chapter settings' Reset: the title follows the default again. */
    fun reset(manga: Manga) = title(manga).delete()

    /**
     * The chapter settings' "Set as default": the title's state becomes the default. With [applyToExisting] every
     * library title follows it (their choices go); without, library titles keep what they show now.
     */
    suspend fun setAsDefault(manga: Manga, applyToExisting: Boolean) {
        val oldDefault = shownByDefault.get()
        val newDefault = isShown(manga)
        title(manga).delete()
        val library = getFavorites.await().map(::titleKey).filter { it != titleKey(manga) }
        if (applyToExisting) {
            library.forEach { preferenceStore.getString(it).delete() }
        } else if (oldDefault != newDefault) {
            val pin = ChapterThumbnails.choiceFor(oldDefault, newDefault)
            library.map { preferenceStore.getString(it) }.filter { it.get().isEmpty() }.forEach { it.set(pin) }
        }
        shownByDefault.set(newDefault)
        // Choices that now equal the default go, so those titles follow it
        preferenceStore.getAll().keys
            .filter { it.startsWith(TITLE_PREFIX) }
            .map { preferenceStore.getString(it) }
            .filter { ChapterThumbnails.shown(it.get(), newDefault) == newDefault }
            .forEach { it.delete() }
    }

    companion object {
        const val DEFAULT_KEY = "pref_neiro_chapter_thumbnails"
        const val TITLE_PREFIX = "neiro_chapter_thumbnails_"

        fun titleKey(manga: Manga) = "$TITLE_PREFIX${manga.source}_${manga.url}"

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
    val key = manga?.let { ChapterThumbnailPreferences.titleKey(it) }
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
