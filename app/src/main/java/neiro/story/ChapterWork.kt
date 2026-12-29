package neiro.story

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import eu.kanade.tachiyomi.ui.manga.ChapterList
import eu.kanade.tachiyomi.ui.manga.MangaViewModel
import neiro.chapters.chapterSettings
import neiro.chapters.rememberChapterSettings
import neiro.chapters.sortGroupRows
import neiro.chapters.usualGroup
import neiro.downloads.KeptRow
import neiro.downloads.NotOnSource
import neiro.downloads.hiddenDownloads
import neiro.downloads.rememberNotOnSource
import neiro.live.isSold
import neiro.match.unmatched
import neiro.place.SeriesStand
import neiro.preview.ChapterLanguage
import neiro.preview.ChapterLanguageFilter
import neiro.preview.ChapterLanguages
import neiro.preview.appLocale
import neiro.preview.languageName
import neiro.track.ListEntry
import neiro.uploads.ChapterUploads
import neiro.uploads.GroupFacts
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import tachiyomi.source.local.isLocal
import java.util.Locale
import kotlin.time.Clock

/** What [ChapterWork] goes by: Mihon's [state], and what else is known and set. */
internal data class ChapterInput(
    val state: MangaViewModel.State.Success,
    val stand: SeriesStand?,
    val kept: Map<String, KeptRow>,
    val fromPlace: Boolean,
    val hiddenLanguages: Set<String>,
    val mode: ChapterUploads.Mode,
    val ranking: List<String>,
    val locale: Locale,
) {
    companion object {
        /** What [rememberChapterWork] will ask for first, before there is a page. */
        fun of(context: Context, state: MangaViewModel.State.Success, stand: SeriesStand?): ChapterInput {
            val settings = chapterSettings(context, state.manga)
            return ChapterInput(
                state = state,
                stand = stand,
                kept = NotOnSource.kept(state.manga),
                fromPlace = ChapterOrderPreferences.instance.isFromPlace(state.manga),
                hiddenLanguages = settings.hidden,
                mode = settings.mode,
                ranking = settings.ranking,
                locale = context.resources.configuration.locales[0] ?: Locale.getDefault(),
            )
        }
    }
}

/**
 * All that the page says of a series' chapters and takes longer the more there are, worked out from one [input] away from
 * the main thread. The page is drawn from this alone, so its parts always agree.
 */
@Immutable
class ChapterWork internal constructor(internal val input: ChapterInput, facts: Facts) {
    val state: MangaViewModel.State.Success = input.state
    private val uploads = state.chapters.map { it.chapter }

    /** The rows with the chapters before your place, and without them. */
    private val open = rowsOf(facts, isOpen = true)
    private val closed = if (open.folded.isEmpty()) open else rowsOf(facts, isOpen = false)

    /** Null while the groups' chapters aren't read. */
    internal val facts: GroupFacts = facts.groups

    /** The chapters Mihon doesn't hand out: the excluded groups'. */
    internal val leftOut: List<Chapter> = facts.leftOut

    internal val hasLocked: Boolean = Clock.System.now().let { now -> uploads.any { it.isSold(now) } }

    /** The languages of the series and their labels. */
    internal val labels: List<Pair<ChapterLanguage, String>> =
        ChapterLanguageFilter.labels(ChapterLanguageFilter.languages(uploads)) { languageName(it, input.locale) }

    /** An exclusion no chapter names, like a joint credit stored whole by older versions, still hides chapters. */
    internal val groupRows: List<String> = sortGroupRows(
        state.availableScanlators + state.excludedScanlators,
        input.ranking,
        facts.groups.siteOrder,
        facts.groups.coverage,
    )
    internal val shows: Map<String, Int> =
        GroupFacts.credits(uploads.asSequence().filter { it.id !in state.listed.hidden })
    internal val usualGroup: String? = usualGroup(input.mode, state.availableScanlators, shows)
    internal val languages: ChapterLanguages = ChapterLanguages.of(state.chapterListItems, input.kept)

    /** The chapters whose numbers the page says are all that may be listed, whatever its filters hide. */
    internal val count: Int
    internal val read: Int

    /** Where reading is by the chapters' numbers, and the last one read. */
    internal val place: Double = ListEntry.placeOf(uploads)
    internal val last: Double? = uploads.maxOfOrNull { if (it.read) it.chapterNumber else 0.0 }

    /** How many downloaded ones the filters hide. */
    internal val hiddenDownloads: Int

    /** The kept rows without a chapter of the source, by where they are from. */
    internal val unmatched: Map<String, List<ChapterList.Item>> = state.chapters.filter { unmatched(it, input.kept) }
        .groupBy { input.kept.getValue(it.chapter.url).origin.orEmpty() }

    /** How many chapters there are although none is listed. */
    internal val unlisted: Int = if (state.processedChapters.isEmpty()) chaptersIn(uploads, input.mode) else 0

    init {
        val isAnyRead = !state.downloadedOnly || state.manga.isLocal()
        val counted = state.chapters.filter { it.id !in state.listed.hidden && (isAnyRead || it.isDownloaded) }
        count = counted.size
        read = counted.count { it.chapter.read }
        // A listed chapter's other uploads are behind its mark
        val others = state.processedChapters.flatMapTo(HashSet()) { item -> item.others.map { it.id } }
        val alone = state.chapters.filterNot { it.id in others }
        hiddenDownloads =
            hiddenDownloads(alone, state.processedChapters, ChapterList.Item::id, ChapterList.Item::isDownloaded)
        // Composition would build it otherwise
        val _ = state.chapterThumbnailRatio
    }

    internal fun list(isOpen: Boolean): StoryList = if (isOpen) open else closed

    private fun rowsOf(facts: Facts, isOpen: Boolean) = StoryList.of(
        listed = state.chapterListItems,
        descending = state.manga.sortDescending(),
        stand = input.stand,
        fromPlace = input.fromPlace,
        open = isOpen,
        byNumber = state.manga.sorting.let {
            it == Manga.CHAPTER_SORTING_NUMBER || it == Manga.CHAPTER_SORTING_SOURCE
        },
        // Mihon's setting for gaps counts for these too
        sources = StoryList.Sources(facts.groups, state.excludedScanlators).takeUnless { state.hideMissingChapters },
    )

    /** What each group has, made from [key]. */
    internal class Facts(val key: List<Any?>, val leftOut: List<Chapter>, val groups: GroupFacts)

    /** Reads the groups' chapters, by [read], only when what they are made from changed. */
    internal class Worker(private val read: suspend (Long, Set<Long>) -> List<Chapter>) {
        private var facts: Facts? = null

        suspend fun work(input: ChapterInput): ChapterWork {
            val state = input.state
            val keptUrls = state.listFilter.keptUrls
            // Not what reading changes
            val key = state.chapters.mapTo(arrayListOf<Any?>()) { (chapter) ->
                with(chapter) { listOf(id, url, name, number, volume, language, scanlators, sourceOrder) }
            }
            key.addAll(listOf(state.manga.id, state.availableScanlators, input.hiddenLanguages, keptUrls))
            val known = facts?.takeIf { it.key == key } ?: run {
                val ids = state.chapters.mapTo(HashSet()) { it.id }
                val all = read(state.manga.id, ids)
                Facts(
                    key = key,
                    leftOut = all.filterNot { it.id in ids },
                    groups = GroupFacts.of(all, input.hiddenLanguages) { it.url in keptUrls },
                )
            }.also { facts = it }
            return ChapterWork(input, known)
        }
    }
}

/** The newest [ChapterWork] for [state], the last one while that is worked out; null until there is one. */
@Composable
fun rememberChapterWork(state: MangaViewModel.State): ChapterWork? {
    if (state !is MangaViewModel.State.Success) return null
    val model = storyOf(state.manga.id)
    val settings = rememberChapterSettings(state.manga)
    val input = rememberNotOnSource(state.manga)?.let { kept ->
        ChapterInput(
            state = state,
            stand = model.stand,
            kept = kept,
            fromPlace = rememberFromPlace(state.manga),
            hiddenLanguages = settings.hidden,
            mode = settings.mode,
            ranking = settings.ranking,
            locale = appLocale(),
        )
    }
    // Without knowing where the series stands the chapters would be in another order at first
    val isKnown = model.isKnown
    SideEffect { if (isKnown && input != null) model.workOn(input) }
    return model.work
}
