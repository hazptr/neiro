package neiro.uploads

import android.app.Application
import androidx.compose.runtime.Immutable
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.data.download.DownloadCache
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import logcat.LogPriority
import mihon.core.metro.metroGraph
import neiro.data.db.NeiroDb
import neiro.downloads.NotOnSource
import neiro.preview.ChapterLanguageFilter
import neiro.preview.ChapterLanguagePreferences
import neiro.series.SeriesKey
import neiro.series.SeriesSettings
import neiro.series.SeriesSettingsImport
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.getEnum
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.repository.MangaRepository
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * The chapter upload settings: global defaults in the app's preference store, and each title's own order, mode
 * and seeded groups in [SeriesSettings], keyed by its source id and URL. Both go into backups with the app settings.
 */
@Inject
@SingleIn(AppScope::class)
class ChapterUploadsPreferences(
    private val preferenceStore: PreferenceStore,
    private val seriesSettings: SeriesSettings,
) {

    /** Groups whose uploads are excluded when a title first lists them. */
    val blockedGroups: Preference<Set<String>> = preferenceStore.getStringSet(BLOCKED_KEY, emptySet())

    /** Groups "One per chapter" prefers, most preferred first. */
    val preferredGroups: Preference<List<String>> = preferenceStore.groupList(PREFERRED_KEY)

    /** The mode for titles without their own. */
    val mode = preferenceStore.getEnum("pref_neiro_uploads_mode", ChapterUploads.Mode.ONE_PER_CHAPTER)

    /** The title's own group order, most preferred first; empty for the global preferred groups. */
    fun titleOrder(manga: Manga): Preference<List<String>> = seriesSettings.preference(
        manga,
        SeriesSettings.UPLOADS_GROUP_ORDER,
        emptyList(),
        encode = { it.ifEmpty { null }?.let(GroupListFormat::encode) },
        decode = GroupListFormat::decode,
    )

    /** The title's own mode's name, or empty for the global mode. */
    fun titleMode(manga: Manga): Preference<String> = seriesSettings.preference(
        manga,
        SeriesSettings.UPLOADS_MODE,
        "",
        encode = { it.ifEmpty { null } },
        decode = { it },
    )

    /** Group names Neiro excluded for the title from the blocklist, so they're never excluded again. */
    fun seeded(manga: Manga): Preference<Set<String>> = seriesSettings.preference(
        manga,
        SeriesSettings.UPLOADS_SEEDED,
        emptySet(),
        encode = { it.ifEmpty { null }?.let(SeriesSettingsImport::encodeSet) },
        decode = SeriesSettingsImport::decodeSet,
    )

    /** Sets [seeded] for [manga], returning once it is stored: it must hold every group excluded with it. */
    suspend fun setSeeded(manga: Manga, groups: Set<String>) = seriesSettings.setNow(
        SeriesKey.of(manga),
        SeriesSettings.UPLOADS_SEEDED,
        groups.ifEmpty { null }?.let(SeriesSettingsImport::encodeSet),
    )

    /** The uploads the reader picked for the title's chapters, for One per chapter; in backups with the series. */
    fun picks(manga: Manga): Preference<List<UploadPick>> = picks(SeriesKey.of(manga))

    fun picks(key: SeriesKey): Preference<List<UploadPick>> = seriesSettings.preference(
        key,
        SeriesSettings.UPLOADS_PICKS,
        emptyList(),
        encode = UploadPicks::encode,
        decode = UploadPicks::decode,
    )

    /** Emits at once and whenever a default or any title's setting may have changed. */
    fun changes(): Flow<Unit> =
        combine(seriesSettings.changes(), mode.changes(), preferredGroups.changes()) { _, _, _ -> }

    fun effectiveMode(manga: Manga): ChapterUploads.Mode = effectiveMode(titleMode(manga).get(), mode.get())

    /** The title's own order when it has one, else the global preferred groups. */
    fun effectiveOrder(manga: Manga): List<String> = effectiveOrder(titleOrder(manga).get(), preferredGroups.get())

    companion object {
        /** The mode named [titleMode], or [default] for a title without its own. */
        fun effectiveMode(titleMode: String, default: ChapterUploads.Mode): ChapterUploads.Mode =
            ChapterUploads.Mode.entries.firstOrNull { it.name == titleMode } ?: default

        /** [titleOrder], or the [preferred] groups for a title without its own. */
        fun effectiveOrder(titleOrder: List<String>, preferred: List<String>): List<String> =
            titleOrder.ifEmpty { preferred }

        const val PREFERRED_KEY = "pref_neiro_uploads_preferred"
        const val BLOCKED_KEY = "pref_neiro_uploads_blocked"
        const val TITLE_ORDER_PREFIX = "neiro_uploads_group_order_"

        fun titleOrderKey(titleKey: String) = "$TITLE_ORDER_PREFIX$titleKey"

        /** For code Mihon calls without a context (chapter filters, chapter sync). */
        val instance: ChapterUploadsPreferences by lazy {
            Injekt.get<Application>().metroGraph<ChapterUploadsGraph>().chapterUploadsPreferences
        }
    }
}

@ContributesTo(AppScope::class)
interface ChapterUploadsGraph {
    val chapterUploadsPreferences: ChapterUploadsPreferences
    val mangaRepository: MangaRepository
    val chapterRepository: ChapterRepository
    val libraryGroups: LibraryGroups
    val neiroDb: NeiroDb
    val downloadCache: DownloadCache
}

/**
 * Mihon's chapter filters, plus Neiro's: the title's hidden languages ([ChapterLanguageFilter]), then one upload per
 * chapter in that mode, by a [Settings] snapshot. [keepId] (a chapter being opened) is always kept.
 */
object ChapterListFilter {

    /**
     * What the filter reads for one title: its [hiddenLanguages], its uploads [mode] and group [order] (its own or the
     * defaults), and, only for One per chapter, the URLs of its rows kept after the source dropped them ([keptUrls]),
     * its [picks] and where its [downloads] are. Equal settings filter alike, so a state holding them changes when they
     * do.
     */
    @Immutable
    data class Settings(
        val hiddenLanguages: Set<String>,
        val mode: ChapterUploads.Mode,
        val order: List<String>,
        val keptUrls: Set<String>,
        val picks: List<UploadPick> = emptyList(),
        val downloads: SeriesDownloads? = null,
    ) {
        /** Whether the settings can hide any chapter. */
        val filters: Boolean
            get() = hiddenLanguages.isNotEmpty() || mode == ChapterUploads.Mode.ONE_PER_CHAPTER

        companion object {
            /** [manga]'s settings as they read now. */
            fun of(manga: Manga): Settings {
                val uploads = ChapterUploadsPreferences.instance
                return from(
                    hiddenLanguages = ChapterLanguagePreferences.instance.hidden(manga).get(),
                    mode = uploads.effectiveMode(manga),
                    order = uploads.effectiveOrder(manga),
                    picks = uploads.picks(manga).get(),
                    downloads = SeriesDownloads.of(manga),
                    kept = { NotOnSource.kept(manga).keys },
                )
            }

            /** The settings of a title in [mode]; [kept] is read only for One per chapter. */
            fun from(
                hiddenLanguages: Set<String>,
                mode: ChapterUploads.Mode,
                order: List<String>,
                picks: List<UploadPick> = emptyList(),
                downloads: SeriesDownloads? = null,
                kept: () -> Set<String>,
            ): Settings {
                val one = mode == ChapterUploads.Mode.ONE_PER_CHAPTER
                return Settings(
                    hiddenLanguages = hiddenLanguages,
                    mode = mode,
                    order = order,
                    keptUrls = if (one) kept() else emptySet(),
                    picks = if (one) picks else emptyList(),
                    downloads = downloads.takeIf { one },
                )
            }
        }
    }

    /** What a list shows of its chapters: all but the [hidden] ids. */
    @Immutable
    class Listed internal constructor(
        val hidden: Set<Long>,
        private val copies: Map<Long, ChapterCopies>,
        /** How many are hidden for their language. */
        val languages: Int = 0,
    ) {
        /** The other uploads of the shown chapter [id], the next best first; none in All uploads. */
        fun others(id: Long): List<Chapter> = copies[id]?.others.orEmpty()

        /** The shown ones of [items], each through [withOthers] when its chapter has other uploads. */
        fun <T> of(items: Sequence<T>, id: (T) -> Long, withOthers: (T, List<Chapter>) -> T): Sequence<T> = items
            .filter { id(it) !in hidden }
            .map { item -> others(id(item)).let { if (it.isEmpty()) item else withOthers(item, it) } }
    }

    /** What the list of [chapters] shows by [settings]. */
    fun list(chapters: List<Chapter>, settings: Settings, keepId: Long? = null): Listed {
        val shown = ChapterLanguageFilter.shown(chapters, settings.hiddenLanguages, keepId) { it }
        val hidden = HashSet<Long>()
        if (shown.size < chapters.size) {
            chapters.mapTo(hidden) { it.id }
            shown.forEach { hidden -= it.id }
        }
        val languages = hidden.size
        if (settings.mode != ChapterUploads.Mode.ONE_PER_CHAPTER) return Listed(hidden, emptyMap(), languages)
        val copies = copies(shown, settings, keepId).filter { it.others.isNotEmpty() }
        copies.forEach { copy -> copy.others.mapTo(hidden) { it.id } }
        return Listed(hidden, copies.associateBy { it.shown.id }, languages)
    }

    /**
     * How many chapters the list of [chapters] has: in One per chapter one that is read or bookmarked in any upload is,
     * so which upload shows doesn't matter here.
     */
    fun counts(chapters: List<Chapter>, settings: Settings): ChapterCounts {
        val shown = ChapterLanguageFilter.shown(chapters, settings.hiddenLanguages, keepId = null) { it }
        val cells = if (settings.mode == ChapterUploads.Mode.ONE_PER_CHAPTER) {
            SameChapter.cells(shown) { it.url in settings.keptUrls }
        } else {
            shown.map(::listOf)
        }
        return ChapterCounts(
            total = cells.size.toLong(),
            read = cells.count { cell -> cell.any { it.read } }.toLong(),
            bookmarked = cells.count { cell -> cell.any { it.bookmark } }.toLong(),
        )
    }

    /** The upload the reader picked for the chapter that [id], one of [chapters], is an upload of; null without. */
    fun picked(chapters: List<Chapter>, settings: Settings, id: Long): Chapter? {
        if (settings.picks.isEmpty()) return null
        val cells = SameChapter.cells(chapters) { it.url in settings.keptUrls }
        val cell = cells.firstOrNull { cell -> cell.any { it.id == id } } ?: return null
        return UploadPicks.Lookup(settings.picks, cells).pick(cell)
    }

    /** The other uploads of the chapter [id], one of [chapters], in either mode: the next best first. */
    fun others(chapters: List<Chapter>, settings: Settings, id: Long): List<Chapter> =
        copies(ChapterLanguageFilter.shown(chapters, settings.hiddenLanguages, id) { it }, settings, id)
            .firstOrNull { it.shown.id == id }?.others.orEmpty()

    private fun copies(chapters: List<Chapter>, settings: Settings, keepId: Long?): List<ChapterCopies> {
        val kept = { chapter: Chapter -> chapter.url in settings.keptUrls }
        return UploadChoice(
            order = settings.order,
            picks = settings.picks,
            keepId = keepId,
            kept = kept,
            downloaded = { settings.downloads?.of(it).orEmpty() },
        ).of(SameChapter.cells(chapters, kept))
    }

    fun <T> apply(items: List<T>, settings: Settings, keepId: Long? = null, chapterOf: (T) -> Chapter): List<T> {
        if (!settings.filters) return items
        val hidden = list(items.map(chapterOf), settings, keepId).hidden
        return if (hidden.isEmpty()) items else items.filterNot { chapterOf(it).id in hidden }
    }

    /** [apply] by [manga]'s settings as they read now ([Settings.of]), for callers without a snapshot. */
    fun <T> apply(items: List<T>, manga: Manga, keepId: Long? = null, chapterOf: (T) -> Chapter): List<T> =
        apply(items, Settings.of(manga), keepId, chapterOf)

    fun <T> apply(items: Sequence<T>, manga: Manga, chapterOf: (T) -> Chapter): Sequence<T> =
        apply(items.toList(), Settings.of(manga), chapterOf = chapterOf).asSequence()

    /**
     * The series [mangaId]'s [Settings], at once and again whenever one changes (its languages, mode, group order and
     * picks, the default mode and preferred groups), for the series screen's state.
     */
    fun settings(mangaId: Long): Flow<Settings> = flow {
        val manga = Injekt.get<Application>().metroGraph<ChapterUploadsGraph>().mangaRepository.getMangaById(mangaId)
        emitAll(ChapterUploadsPreferences.instance.changes().map { Settings.of(manga) }.distinctUntilChanged())
    }

    /** Whether the hidden languages hide any of [items], so the series screen marks its filter active. */
    fun <T> hidesLanguages(items: List<T>, settings: Settings, chapterOf: (T) -> Chapter): Boolean =
        ChapterLanguageFilter.active(items, settings.hiddenLanguages, chapterOf)
}

/** Excludes, per title, blocked groups the first time the title lists them. */
object ChapterUploadsSeeder {

    suspend fun seed(manga: Manga, chapters: List<Chapter>) {
        try {
            val preferences = ChapterUploadsPreferences.instance
            val blocked = preferences.blockedGroups.get()
            if (blocked.isEmpty()) return
            val seeded = preferences.seeded(manga)
            val toSeed = ChapterUploads.groupsToSeed(chapters, blocked, seeded.get())
            if (toSeed.isEmpty()) return
            val repository = Injekt.get<Application>().metroGraph<ChapterUploadsGraph>().mangaRepository
            repository.setExcludedScanlators(manga.id, repository.getExcludedScanlators(manga.id) + toSeed)
            preferences.setSeeded(manga, seeded.get() + toSeed)
        } catch (e: Exception) {
            // The chapter list must still update when this fails
            logcat(LogPriority.ERROR, e)
        }
    }
}

/** An ordered list of group names, stored as a JSON array so a name may hold any character. */
internal fun PreferenceStore.groupList(key: String): Preference<List<String>> = getObjectFromString(
    key = key,
    defaultValue = emptyList(),
    serializer = GroupListFormat::encode,
    deserializer = GroupListFormat::decode,
)

internal object GroupListFormat {
    private val serializer = ListSerializer(String.serializer())

    fun encode(groups: List<String>): String = Json.encodeToString(serializer, groups)

    fun decode(text: String): List<String> = try {
        Json.decodeFromString(serializer, text)
    } catch (_: SerializationException) {
        emptyList()
    } catch (_: IllegalArgumentException) {
        emptyList()
    }
}
