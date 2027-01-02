package neiro.chapters

import androidx.compose.runtime.Immutable
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import mihon.core.metro.AppCoroutineScope
import neiro.preview.ChapterLanguageDisplay
import neiro.preview.ChapterLanguagePreferences
import neiro.story.ChapterOrderPreferences
import neiro.thumbnails.ChapterThumbnailPreferences
import neiro.uploads.ChapterUploads
import neiro.uploads.ChapterUploadsPreferences
import tachiyomi.core.common.preference.TriState
import tachiyomi.domain.chapter.interactor.SetMangaDefaultChapterFlags
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaUpdate
import tachiyomi.domain.manga.repository.MangaRepository

/**
 * The chapter settings of a series that are Neiro's: what the chapter sheet shows of them ([Chosen]), and one function for
 * each thing it does to them. Those that go for Mihon's settings as well do both.
 */
@Inject
class ChapterSettings(
    private val thumbnails: ChapterThumbnailPreferences,
    private val languages: ChapterLanguagePreferences,
    private val order: ChapterOrderPreferences,
    private val locked: LockedFilterPreferences,
    private val uploads: ChapterUploadsPreferences,
    private val mangas: MangaRepository,
    private val library: LibraryPreferences,
    private val defaultFlags: SetMangaDefaultChapterFlags,
    @AppCoroutineScope private val appScope: CoroutineScope,
) {
    /**
     * What holds for a series, by its own choice or the default. [hasOwnGroups]: the [mode] or the order of its groups is its
     * own. The groups [preferred] and [blocked] in every series are by their normalized names.
     */
    @Immutable
    data class Chosen(
        val hiddenLanguages: Set<String>,
        val languageDisplay: ChapterLanguageDisplay,
        val thumbnails: Boolean,
        val mode: ChapterUploads.Mode,
        val hasOwnGroups: Boolean,
        val preferred: Set<String>,
        val blocked: Set<String>,
    )

    fun chosen(manga: Manga) = Chosen(
        hiddenLanguages = languages.hidden(manga).get(),
        languageDisplay = languages.display(manga),
        thumbnails = thumbnails.isShown(manga),
        mode = uploads.effectiveMode(manga),
        hasOwnGroups = uploads.titleMode(manga).get().isNotEmpty() || uploads.titleOrder(manga).get().isNotEmpty(),
        preferred = uploads.preferredGroups.get().mapTo(HashSet(), ChapterUploads::normalized),
        blocked = uploads.blockedGroups.get().mapTo(HashSet(), ChapterUploads::normalized),
    )

    /** [chosen] now and after each change. */
    fun changes(manga: Manga): Flow<Chosen> = combine(
        listOf(
            languages.hidden(manga).changes(),
            languages.displayChanges(manga),
            thumbnails.shownChanges(manga),
            uploads.titleMode(manga).changes(),
            uploads.titleOrder(manga).changes(),
            uploads.mode.changes(),
            uploads.preferredGroups.changes(),
            uploads.blockedGroups.changes(),
        ),
    ) { chosen(manga) }.distinctUntilChanged()

    /** Whether the chapters are listed from your place. Not [chosen]: the rows are worked out by it first. */
    fun isFromPlace(manga: Manga): Boolean = order.isFromPlace(manga)

    fun fromPlaceChanges(manga: Manga): Flow<Boolean> = order.changes(manga)

    /** Whether a page opens with the chapters before your place folded. */
    fun foldsRead(): Boolean = order.foldRead.get()

    fun setLocked(manga: Manga, filter: TriState) = locked.set(manga, filter)

    fun hideLanguages(manga: Manga, hidden: Set<String>) = languages.hidden(manga).set(hidden)

    fun setLanguageDisplay(manga: Manga, display: ChapterLanguageDisplay) = languages.setDisplay(manga, display)

    fun showThumbnails(manga: Manga, isShown: Boolean) = thumbnails.setShown(manga, isShown)

    fun setFromPlace(manga: Manga, isFromPlace: Boolean) = order.set(manga, isFromPlace)

    fun setOnePerChapter(manga: Manga, isOnePerChapter: Boolean) {
        val mode = if (isOnePerChapter) ChapterUploads.Mode.ONE_PER_CHAPTER else ChapterUploads.Mode.ALL_UPLOADS
        uploads.titleMode(manga).set(mode.name)
    }

    /** The groups of [manga], most preferred first. */
    fun setGroupOrder(manga: Manga, groups: List<String>) = uploads.titleOrder(manga).set(groups)

    /** [manga] has no uploads mode or group order of its own any more. */
    fun useDefaultGroups(manga: Manga) {
        uploads.titleMode(manga).delete()
        uploads.titleOrder(manga).delete()
    }

    /** The uploads mode and group order of [manga] are every series'. */
    fun setGroupsAsDefault(manga: Manga) {
        uploads.mode.set(uploads.effectiveMode(manga))
        val own = uploads.titleOrder(manga).get()
        if (own.isNotEmpty()) {
            uploads.preferredGroups.set(ChapterUploads.distinctGroups(own + uploads.preferredGroups.get()))
        }
        useDefaultGroups(manga)
    }

    /** Puts [group] first in every series, or takes it off that list. */
    fun prefer(group: String, isPreferred: Boolean) {
        val others = uploads.preferredGroups.get().without(group)
        uploads.preferredGroups.set(if (isPreferred) listOf(group) + others else others)
    }

    /** Hides [group] in every series from now on, or no longer. */
    fun block(group: String, isBlocked: Boolean) {
        val others = uploads.blockedGroups.get().without(group).toSet()
        uploads.blockedGroups.set(if (isBlocked) others + group else others)
    }

    /** All of [manga]'s Show filters off, Mihon's too. */
    fun clearFilters(manga: Manga) {
        locked.set(manga, TriState.DISABLED)
        appScope.launch { mangas.clearFilters(manga) }
    }

    /** [manga] follows the defaults and hides no language. */
    fun reset(manga: Manga) {
        thumbnails.reset(manga)
        languages.reset(manga)
        order.reset(manga)
        locked.reset(manga)
        appScope.launch { defaultFlags.await(manga) }
    }

    /**
     * What [manga] has is the default, and with [applyToExisting] every library series follows it. Goes on when nobody
     * waits for it any more.
     */
    suspend fun setAsDefault(manga: Manga, applyToExisting: Boolean) = appScope.launch {
        // Before Mihon's own defaults change, which the order goes by
        thumbnails.setAsDefault(manga, applyToExisting)
        languages.setAsDefault(manga, applyToExisting)
        order.setAsDefault(manga, applyToExisting)
        locked.setAsDefault(manga, applyToExisting)
        library.setChapterSettingsDefault(manga)
        if (applyToExisting) defaultFlags.awaitAll()
    }.join()
}

/** All of [manga]'s Show filters that are Mihon's off at once: Mihon's setters each write the flags they were given. */
internal suspend fun MangaRepository.clearFilters(manga: Manga) {
    val filters = Manga.CHAPTER_UNREAD_MASK or Manga.CHAPTER_DOWNLOADED_MASK or Manga.CHAPTER_BOOKMARKED_MASK
    val _ = update(MangaUpdate(manga.id) { chapterFlags = manga.chapterFlags and filters.inv() })
}

internal fun Iterable<String>.without(group: String): List<String> =
    filterNot { ChapterUploads.normalized(it) == ChapterUploads.normalized(group) }
