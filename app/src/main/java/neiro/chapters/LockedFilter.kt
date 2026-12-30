package neiro.chapters

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.transformLatest
import mihon.core.metro.metroGraph
import neiro.library.SeriesKey
import neiro.live.isSold
import neiro.series.SeriesSettings
import neiro.series.setChoiceAsDefault
import neiro.uploads.ChapterListFilter
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.TriState
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ContentAccess
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.applyFilter
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * A series' Locked filter: its own choice, else the default (off), kept and set as default the way
 * [neiro.thumbnails.ChapterThumbnailPreferences] keeps the thumbnails choice. Not in Mihon's `chapterFlags`: Mihon and
 * its forks share that field through backups, may give any free bit a meaning of their own, and clear the bits they
 * don't know when they set the defaults.
 */
@SingleIn(AppScope::class)
class LockedFilterPreferences internal constructor(
    private val preferences: SharedPreferences,
    private val seriesSettings: SeriesSettings,
) {

    @Inject
    constructor(context: Context, seriesSettings: SeriesSettings) : this(
        PreferenceManager.getDefaultSharedPreferences(context),
        seriesSettings,
    )

    private val byDefault: Preference<String> = AndroidPreferenceStore(preferences).getString(DEFAULT_KEY, OFF)

    /** The series' own choice; empty for the default. */
    private fun choice(manga: Manga): Preference<String> = seriesSettings.preference(
        manga,
        SeriesSettings.CHAPTERS_LOCKED,
        default = "",
        encode = { it.ifEmpty { null } },
        decode = { it },
    )

    fun filter(manga: Manga): TriState = filterOf(choice(manga).get().ifEmpty { byDefault.get() })

    /** A choice equal to the default is not kept, so the series follows it. */
    fun set(manga: Manga, filter: TriState) =
        choice(manga).set(filter.value.takeIf { it != byDefault.get() }.orEmpty())

    fun reset(manga: Manga) = choice(manga).delete()

    /**
     * [target] takes over what [current] has, as a migration does with Mihon's filters. Part of the caller's database
     * transaction when there is one ([SeriesSettings.copy]).
     */
    suspend fun copy(current: Manga, target: Manga) =
        seriesSettings.copy(SeriesKey.of(current), SeriesKey.of(target), SeriesSettings.CHAPTERS_LOCKED)

    /** The chapter settings' "Set as default", as [setChoiceAsDefault] does it. */
    suspend fun setAsDefault(manga: Manga, applyToExisting: Boolean) {
        val old = byDefault.get()
        val new = filter(manga).value
        seriesSettings.setChoiceAsDefault(
            manga,
            SeriesSettings.CHAPTERS_LOCKED,
            applyToExisting,
            pin = old.takeIf { it != new },
            newDefault = new,
            commitDefault = { preferences.edit().putString(DEFAULT_KEY, new).commit() },
            restoreDefault = { byDefault.set(old) },
        )
    }

    companion object {
        const val DEFAULT_KEY = "pref_neiro_chapters_locked"

        private const val OFF = "off"
        private const val ONLY = "only"
        private const val WITHOUT = "without"

        /** The values a choice is stored as. */
        internal val VALUES = setOf(OFF, ONLY, WITHOUT)

        private val TriState.value: String
            get() = when (this) {
                TriState.DISABLED -> OFF
                TriState.ENABLED_IS -> ONLY
                TriState.ENABLED_NOT -> WITHOUT
            }

        private fun filterOf(value: String): TriState = TriState.entries.firstOrNull { it.value == value }
            ?: TriState.DISABLED

        /** For Mihon code without a context. */
        val instance: LockedFilterPreferences by lazy {
            Injekt.get<Application>().metroGraph<LockedFilterGraph>().lockedFilterPreferences
        }
    }
}

@ContributesTo(AppScope::class)
interface LockedFilterGraph {
    val lockedFilterPreferences: LockedFilterPreferences
}

/** Mihon's kind of chapter filter for the locked ones: those [neiro.downloads.LockedChapters] keeps out of the queue. */
object LockedFilter {

    fun <T> apply(items: Sequence<T>, filter: TriState, chapterOf: (T) -> Chapter): Sequence<T> {
        if (filter == TriState.DISABLED) return items
        val now = Clock.System.now()
        return items.filter { item -> applyFilter(filter) { chapterOf(item).isSold(now) } }
    }

    fun <T> apply(items: Sequence<T>, manga: Manga, chapterOf: (T) -> Chapter): Sequence<T> =
        apply(items, LockedFilterPreferences.instance.filter(manga), chapterOf)

    /** What the reader goes through of [chapters] when it [skips] filtered ones: the one opened, [chapterId], stays. */
    fun forReader(chapters: List<Chapter>, manga: Manga, chapterId: Long, skips: Boolean): List<Chapter> {
        if (!skips) return chapters
        val shown = apply(chapters.asSequence(), manga) { it }.mapTo(HashSet()) { it.id }
        return chapters.filter { it.id in shown || it.id == chapterId }
    }

    /**
     * [series], and while its filter is on the same again whenever one of its [chapters] opens, [with] the settings
     * that say so ([ChapterListFilter.Settings.openedAt]).
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun <T> asChaptersOpen(
        series: Flow<T>,
        settings: (T) -> ChapterListFilter.Settings,
        chapters: (T) -> List<Chapter>,
        with: (T, ChapterListFilter.Settings) -> T,
    ): Flow<T> = series.transformLatest { one ->
        val filter = settings(one)
        if (filter.locked == TriState.DISABLED) return@transformLatest emit(one)
        val times = chapters(one).mapNotNull { (it.contentAccess as? ContentAccess.Scheduled)?.unlockAt }.sorted()
        while (true) {
            val now = Clock.System.now()
            emit(with(one, filter.copy(openedAt = times.lastOrNull { it <= now })))
            val next: Instant = times.firstOrNull { it > now } ?: break
            delay(next - now)
        }
    }
}
