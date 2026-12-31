package neiro.story

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.Provider
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.ui.manga.MangaViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import mihon.core.metro.metroGraph
import neiro.related.SeriesRelatedViewModel

@ContributesTo(AppScope::class)
interface SeriesModelsGraph {
    val seriesModels: SeriesModels
}

/**
 * The view models of a series' page, made while the finger is still on its cover: the page is whole in its first frame then,
 * instead of after some that wait for them. Only what a page would do anyway may happen for a mere touch, so there are
 * none for a series outside the library or one that its source would be asked for. Main thread only.
 */
@Inject
@SingleIn(AppScope::class)
class SeriesModels(
    private val ahead: SeriesAhead,
    private val mangaModels: MangaViewModel.Factory,
    private val storyModels: Provider<StoryViewModel>,
    private val relatedModels: SeriesRelatedViewModel.Factory,
) {
    /** A [model] nobody else has yet, so it is cleared here. */
    private class Made(val mangaId: Long, val model: ViewModel, private val store: ViewModelStore) {
        fun clear() = store.clear()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var press: Job? = null
    private val made = mutableListOf<Made>()

    /** A finger came down on the cover of [mangaId]. */
    fun pressed(mangaId: Long) {
        drop()
        press = scope.launch {
            delay(PRESS_MS)
            val read = ahead.anew(mangaId) ?: return@launch
            if (!read.manga.favorite || !read.manga.initialized || read.shown.isEmpty()) return@launch
            val manga = make(mangaId) { mangaModels.create(mangaId, isFromSource = false) }
            val _ = make(mangaId) { relatedModels.create(mangaId) }
            val story = make(mangaId) { storyModels() }
            story.start(mangaId)
            story.prepare(manga.state)
            delay(KEPT_MS)
            drop()
        }
    }

    /** Nothing opens, or something that has its own. */
    fun drop() {
        press?.cancel()
        press = null
        made.forEach(Made::clear)
        made.clear()
    }

    /** The three of a page, which has them from then on: those made for it, else new ones. */
    fun manga(mangaId: Long, isFromSource: Boolean): MangaViewModel {
        // The others would follow one that isn't the page's
        if (isFromSource) drop()
        return take(mangaId) ?: mangaModels.create(mangaId, isFromSource).also { drop() }
    }

    fun related(mangaId: Long): SeriesRelatedViewModel = take(mangaId) ?: relatedModels.create(mangaId)

    fun story(mangaId: Long): StoryViewModel = take(mangaId) ?: storyModels()

    private inline fun <reified M : ViewModel> make(mangaId: Long, crossinline create: () -> M): M {
        val store = ViewModelStore()
        val model = ViewModelProvider.create(store, viewModelFactory { initializer { create() } })[M::class]
        made += Made(mangaId, model, store)
        return model
    }

    private inline fun <reified M : ViewModel> take(mangaId: Long): M? {
        val found = made.find { it.mangaId == mangaId && it.model is M } ?: return null
        made -= found
        return found.model as M
    }

    companion object {
        /** A finger that scrolls has moved by then. */
        private const val PRESS_MS = 25L
        private const val KEPT_MS = 2000L

        fun of(context: Context): SeriesModels = context.metroGraph<SeriesModelsGraph>().seriesModels
    }
}
