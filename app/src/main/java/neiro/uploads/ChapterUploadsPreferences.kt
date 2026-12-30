package neiro.uploads

import android.app.Application
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import mihon.core.metro.AppCoroutineScope
import mihon.core.metro.metroGraph
import neiro.chapters.LockedFilterPreferences
import neiro.library.SeriesKey
import neiro.series.SeriesSettings
import neiro.series.SeriesSettingsImport
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.getEnum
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
        val instance: ChapterUploadsPreferences get() = SeriesLists.graph.chapterUploadsPreferences
    }
}

@ContributesTo(AppScope::class)
interface ChapterUploadsGraph {
    @AppCoroutineScope val appScope: CoroutineScope
    val chapterUploadsPreferences: ChapterUploadsPreferences
    val mangaRepository: MangaRepository
    val chapterRepository: ChapterRepository
    val libraryGroups: LibraryGroups
    val lockedFilterPreferences: LockedFilterPreferences
    val seriesListFilter: SeriesListFilter
    val shownUploads: ShownUploads
    val chapterListCounts: ChapterListCounts
}

/**
 * The one static door to what says which chapters a series shows, for Mihon's code and for screens. A class of ours gets
 * [filter], [shown] or [counts] through its constructor.
 */
object SeriesLists {
    internal val graph: ChapterUploadsGraph by lazy { Injekt.get<Application>().metroGraph<ChapterUploadsGraph>() }

    val filter: SeriesListFilter get() = graph.seriesListFilter
    val shown: ShownUploads get() = graph.shownUploads
    val counts: ChapterListCounts get() = graph.chapterListCounts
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
    } catch (_: IllegalArgumentException) {
        emptyList()
    }
}
