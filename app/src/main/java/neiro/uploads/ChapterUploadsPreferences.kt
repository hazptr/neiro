package neiro.uploads

import android.app.Application
import androidx.compose.runtime.Immutable
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import logcat.LogPriority
import mihon.core.metro.metroGraph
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
    val mode = preferenceStore.getEnum("pref_neiro_uploads_mode", ChapterUploads.Mode.ALL_UPLOADS)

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
}

/**
 * Mihon's chapter filters, plus Neiro's: the title's hidden languages ([ChapterLanguageFilter]), then one upload per
 * chapter in that mode, by a [Settings] snapshot. [keepId] (a chapter being opened) is always kept.
 */
object ChapterListFilter {

    /**
     * What the filter reads for one title: its [hiddenLanguages], its uploads [mode] and group [order] (its own or the
     * defaults), and the URLs of its rows kept after the source dropped them ([keptUrls], read only for One per
     * chapter). Equal settings filter alike, so a state holding them changes when they do.
     */
    @Immutable
    data class Settings(
        val hiddenLanguages: Set<String>,
        val mode: ChapterUploads.Mode,
        val order: List<String>,
        val keptUrls: Set<String>,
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
                    kept = { NotOnSource.kept(manga).keys },
                )
            }

            /** The settings of a title in [mode]; [kept] is read only for One per chapter. */
            fun from(
                hiddenLanguages: Set<String>,
                mode: ChapterUploads.Mode,
                order: List<String>,
                kept: () -> Set<String>,
            ): Settings = Settings(
                hiddenLanguages = hiddenLanguages,
                mode = mode,
                order = order,
                keptUrls = if (mode == ChapterUploads.Mode.ONE_PER_CHAPTER) kept() else emptySet(),
            )
        }
    }

    fun <T> apply(items: List<T>, settings: Settings, keepId: Long? = null, chapterOf: (T) -> Chapter): List<T> {
        val shown = ChapterLanguageFilter.shown(items, settings.hiddenLanguages, keepId, chapterOf)
        if (settings.mode != ChapterUploads.Mode.ONE_PER_CHAPTER) return shown
        return ChapterUploads.onePerChapter(
            shown,
            chapterOf,
            settings.order,
            keepId = keepId,
            notOnSource = { it.url in settings.keptUrls },
        )
    }

    fun <T> apply(items: Sequence<T>, settings: Settings, chapterOf: (T) -> Chapter): Sequence<T> =
        apply(items.toList(), settings, chapterOf = chapterOf).asSequence()

    /** [apply] by [manga]'s settings as they read now ([Settings.of]), for callers without a snapshot. */
    fun <T> apply(items: List<T>, manga: Manga, keepId: Long? = null, chapterOf: (T) -> Chapter): List<T> =
        apply(items, Settings.of(manga), keepId, chapterOf)

    fun <T> apply(items: Sequence<T>, manga: Manga, chapterOf: (T) -> Chapter): Sequence<T> =
        apply(items, Settings.of(manga), chapterOf)

    /**
     * The series [mangaId]'s [Settings], at once and again whenever one changes (its languages, mode and group order,
     * the default mode and preferred groups), for the series screen's state.
     */
    fun settings(mangaId: Long): Flow<Settings> = flow {
        val manga = Injekt.get<Application>().metroGraph<ChapterUploadsGraph>().mangaRepository.getMangaById(mangaId)
        val uploads = ChapterUploadsPreferences.instance
        emitAll(
            combine(
                ChapterLanguagePreferences.instance.hidden(manga).changes(),
                uploads.titleMode(manga).changes(),
                uploads.titleOrder(manga).changes(),
                uploads.mode.changes(),
                uploads.preferredGroups.changes(),
            ) { hidden, titleMode, titleOrder, defaultMode, preferred ->
                Settings.from(
                    hiddenLanguages = hidden,
                    mode = ChapterUploadsPreferences.effectiveMode(titleMode, defaultMode),
                    order = ChapterUploadsPreferences.effectiveOrder(titleOrder, preferred),
                    kept = { NotOnSource.kept(manga).keys },
                )
            },
        )
    }

    /** Whether "One per chapter" hides any of [items], so the series screen marks its filter active. */
    fun <T> hidesUploads(items: List<T>, settings: Settings, chapterOf: (T) -> Chapter): Boolean {
        if (settings.mode != ChapterUploads.Mode.ONE_PER_CHAPTER) return false
        val numbers = HashSet<Double>()
        return items.any { item ->
            val chapter = chapterOf(item)
            chapter.isRecognizedNumber && !numbers.add(chapter.chapterNumber)
        }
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
