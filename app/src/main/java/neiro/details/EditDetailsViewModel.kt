package neiro.details

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import logcat.LogPriority
import neiro.details.EditSession.Companion.with
import neiro.library.HiddenSeries
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.interactor.GetFavorites
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.asMangaCover
import tachiyomi.i18n.MR

/** The editor of series' details, as long as the screen it is on. What it changes is stored at once. */
@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
class EditDetailsViewModel(
    private val context: Context,
    private val store: SeriesEditStore,
    private val writer: EditWriter,
    private val pictures: SeriesPictures,
    private val getFavorites: GetFavorites,
    private val getManga: GetManga,
    private val trackerManager: TrackerManager,
    private val asker: DetailsAsker,
) : ViewModel(),
    EditActions {

    /** The [session] of the series being edited, null for none. [tags]: those of the library, the most used first. */
    internal data class State(val session: EditSession? = null, val tags: List<String> = emptyList())

    private val mutableState = MutableStateFlow(State())
    internal val state: StateFlow<State> = mutableState.asStateFlow()

    private var opening: Job? = null

    private val late = LatePictures(
        session = { state.value.session },
        change = { change(change = it) },
        look = pictures::picture,
        coverNow = pictures::coverNow,
        bannerNow = { id ->
            writer.settle()
            store.observe(id).first().edits.banner
        },
        store = { id, give ->
            draftOf(id)?.let { store(id, it, give(it)) }
            writer.flush()
        },
    )

    private val loading = EditLoading(
        viewModelScope,
        session = { state.value.session },
        change = { change(change = it) },
        ask = asker::ask,
        look = pictures::picture,
        find = asker::search,
        pictures = late,
    )

    init {
        viewModelScope.launch { follow() }
        viewModelScope.launch {
            HiddenSeries.hidden.collect { hidden ->
                if (state.value.session?.ids.orEmpty().any { it in hidden }) close()
            }
        }
    }

    fun open(ids: List<Long>) {
        if (ids.isEmpty() || opening?.isActive == true) return
        opening = viewModelScope.launch {
            val first = draftOf(ids.first()) ?: return@launch
            mutableState.update { it.copy(session = EditSession(ids).loaded(ids.first(), first)) }
            late.opened(ids.first())
            launch { mutableState.update { it.copy(tags = tagsOfLibrary()) } }
            loadNext()
        }
    }

    override fun close() {
        val _ = opening?.cancel()
        late.closed(state.value.session ?: return)
        loading.close()
        mutableState.update { it.copy(session = null) }
        writer.flush()
        pictures.forgetReplaced()
    }

    override fun onCleared() = close()

    /** The app may be gone soon. */
    fun stopped() = writer.flush()

    /** Stored after a pause, or with the next step. */
    override fun typed(field: Any, drawn: Int, change: (EditedSeries) -> SeriesEdits) =
        change(isTyping = true) { it.typed(field, drawn, change) }
    override fun picked(change: (EditedSeries) -> SeriesEdits) = change { it.picked(change) }
    override fun done(change: (EditedSeries) -> SeriesEdits) = change { it.done(change) }
    override fun left() = change { it.left() }
    override fun undo() = change { it.undone() }
    override fun reset() = change { it.reset() }
    override fun resetCover() = change { session -> session.left().stepped(session.id) { it.withoutCover() } }

    /** On to the next series. */
    override fun next() {
        val session = state.value.session ?: return
        val next = session.ids.getOrNull(session.at + 1) ?: return
        viewModelScope.launch(Dispatchers.Main.immediate) {
            if (next !in session.drafts) keep(next, draftOf(next) ?: return@launch)
            // Pressed twice, or closed meanwhile
            if (state.value.session?.at != session.at) return@launch
            change { it.next() }
            loadNext()
        }
    }

    override fun setCover(from: PictureFrom) = bring {
        late.pick(PictureKind.COVER, { OwnCover(pictures.cover(from), link = from.address) }, SeriesDraft::with)
    }

    override fun setBanner(from: PictureFrom) = bring {
        late.pick(PictureKind.BANNER, { pictures.banner(from) }) { draft, banner ->
            draft.with(OneField.Banner.set(draft.series, banner))
        }
    }

    override fun choose(kind: PictureKind, choice: PictureChoice) {
        if (choice.isShown) {
            change { it.keeping(kind) }
            if (choice.isSource && kind == PictureKind.COVER) resetCover()
        } else if (kind == PictureKind.BANNER) {
            val address = (choice.from as? PictureFrom.Web)?.link?.toString()
            done { OneField.Banner.set(it, address ?: OneField.Banner.given(it.given), choice.origin) }
        } else if (choice.isSource) {
            resetCover()
        } else {
            val file = state.value.session?.draft?.load?.pictures?.get(choice.from)?.file ?: return
            val cover = OwnCover(file, choice.origin, choice.from.address)
            change { session -> session.left().stepped(session.id) { it.with(cover) } }
        }
    }

    override fun load() = loading.load()
    override fun load(entry: Long) = loading.load(asker.mangaBaka, entry)
    override fun retry() = loading.retry()
    override fun retry(who: Long) = loading.retry(who)
    override fun look(kind: PictureKind) =
        loading.look(state.value.session?.draft?.choices(kind).orEmpty().map { it.from })
    override fun search(words: String) = loading.search(words)

    override fun takeAll(who: Long) {
        val session = state.value.session ?: return
        val told = session.draft?.load?.told?.find { it.who == who } ?: return
        val step = loading.take(session.id, listOf(told), isAll = true)
        bring { late.take(session.id, listOf(told), step) }
    }

    /** Has [late] get a picture, also when that takes until another series is shown or the editor is closed. */
    private fun bring(get: suspend () -> Unit) {
        val _ = viewModelScope.launch(Dispatchers.Main.immediate) {
            withContext(NonCancellable) {
                try {
                    get()
                } catch (e: Exception) {
                    logcat(LogPriority.WARN, e) { "A picture for a series didn't load" }
                    context.toast(MR.strings.neiro_live_failed)
                }
            }
        }
    }

    /** What stands after a field's name when its value is [edit]ed: whose it is. */
    override fun nameOf(origin: Origin?): String? = origin?.key?.removePrefix("tracker:")?.toLongOrNull()
        ?.let { trackerManager.get(it)?.name }

    override fun tracker(id: Long): Tracker? = trackerManager.get(id)

    private fun change(isTyping: Boolean = false, change: (EditSession) -> EditSession) {
        val before = state.value.session ?: return
        val after = change(before)
        mutableState.update { it.copy(session = after) }
        after.drafts.forEach { (id, now) -> before.drafts[id]?.let { store(id, it, now) } }
        if (!isTyping) writer.flush()
        if (after.id != before.id) {
            loading.left(before.id)
            loading.shown(isNext = after.at > before.at)
        }
    }

    private fun store(id: Long, old: SeriesDraft, now: SeriesDraft) {
        val before = old.series.edits
        val after = now.series.edits
        // The link of a cover is stored with it
        if (before.copy(cover = after.cover) != after) writer.write(id, before.copy(cover = after.cover), after)
        if (now.cover != old.cover || before.cover != after.cover) pictures.setCover(id, now.cover, after.cover)
    }

    private suspend fun draftOf(id: Long): SeriesDraft? {
        if (HiddenSeries.awaitIsHidden(id)) return null
        writer.settle()
        val manga = getManga.await(id) ?: return null
        late.settle(id)
        val series = store.observe(id).first()
        val link = series.edits.cover
        val cover = pictures.coverOf(id)?.let { OwnCover(it, link?.from, link?.value) }
        return SeriesDraft(
            if (cover == null) series else series.copy(edits = series.edits.copy(cover = null)),
            manga.asMangaCover(),
            cover,
            hadCover = cover != null,
            asks = asker.whom(manga),
        )
    }

    /** So that Next doesn't wait. */
    private suspend fun loadNext() {
        val session = state.value.session ?: return
        val next = session.ids.getOrNull(session.at + 1)?.takeIf { it !in session.drafts } ?: return
        draftOf(next)?.let { keep(next, it) }
    }

    private fun keep(id: Long, draft: SeriesDraft) {
        mutableState.update { state ->
            state.copy(session = state.session?.let { if (id in it.drafts) it else it.loaded(id, draft) })
        }
        late.opened(id)
    }

    /** What the source of the series shown says from now on. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun follow() = state.map { it.session?.id }.distinctUntilChanged()
        .flatMapLatest { id -> if (id == null) emptyFlow() else store.observe(id).map { id to it.given } }
        .collect { (id, given) -> mutableState.update { it.copy(session = it.session?.given(id, given)) } }

    private suspend fun tagsOfLibrary(): List<String> = withContext(Dispatchers.Default) {
        getFavorites.await().flatMap { it.genre.orEmpty() }.map(String::trim).filter(String::isNotEmpty)
            .groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key }
            .distinctBy(String::lowercase)
    }
}
