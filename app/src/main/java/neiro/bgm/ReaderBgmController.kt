package neiro.bgm

import android.content.Context
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import tachiyomi.core.common.util.system.logcat

/**
 * Background music for one reader session: which track the current page calls for, the session's
 * mute, and the player. Owned by the reader's view model, which only forwards page changes and
 * lifecycle events here.
 */
class ReaderBgmController(
    scope: CoroutineScope,
    context: Context,
    support: ChapterAudioSupport,
    private val readerPreferences: ReaderPreferences,
    private val source: () -> HttpSource?,
) {

    data class State(
        /** Whether the current chapter has background music the reader would play. */
        val available: Boolean = false,
        /** Silences background music for this reading session only. */
        val muted: Boolean = false,
    )

    private val mutableState = MutableStateFlow(State())
    val state = mutableState.asStateFlow()

    private val player = ChapterBgmPlayer(scope, context, support.bgmCache, onSilenced = ::onSilenced)

    /** Whether the loading spinner should show: music is loading and has been for a moment. */
    val loadingSpinner = player.loading.spinnerVisible().stateIn(scope, SharingStarted.Eagerly, false)

    /** Mirrored so the webtoon viewer's scroll listener can skip its audio work without reading a preference. */
    @Volatile
    var enabled = readerPreferences.bgmEnabled.get()
        private set

    /**
     * Last page reported, so flipping a preference or the mute can take effect where the reader
     * already is instead of waiting for the next page change.
     */
    private var lastPage: ReaderPage? = null

    /** The reader is on the screen between chapters, after or before [lastPage]: no music. */
    private var atChapterEnd = false
    private var loggedAudioForChapter: Long? = null

    init {
        readerPreferences.bgmEnabled.changes()
            .onEach {
                enabled = it
                update()
            }
            .launchIn(scope)
    }

    /**
     * Called with the page whose audio should currently be playing.
     *
     * Deliberately separate from the reader's page selection: reading progress tracks the
     * bottom-most visible page, but a source's audio cues are anchored to the image at the top of
     * the viewport - which is how the site itself triggers them. On a tall webtoon strip those are
     * over a page apart, and using the wrong one makes every cue fire early.
     */
    fun onPageChanged(page: ReaderPage) {
        atChapterEnd = false
        lastPage = page
        logChapterAudio(page)
        update()
    }

    private fun update() {
        val page = lastPage ?: return
        val enabled = readerPreferences.bgmEnabled.get()
        val hasMusic = page.chapter.pages?.any { it.musicKey != null } == true
        mutableState.update { it.copy(available = enabled && hasMusic) }
        // Muting pauses the track and gives up audio focus; the cue is still followed, so unmuting
        // plays on from where it stopped, or starts the track the reader has since scrolled to.
        val track = if (enabled && !atChapterEnd) trackOf(page) else null
        player.onPageChanged(track, source(), enabled, state.value.muted, atChapterEnd)
    }

    /** From the webtoon viewer's scroll listener, which reports the same top page many times over. */
    fun onTopPageChanged(page: ReaderPage) {
        // The chapter's last page is still above its end
        if (atChapterEnd && page.chapter == lastPage?.chapter) return
        if (atChapterEnd || page !== lastPage) onPageChanged(page)
    }

    /** From the webtoon viewer, which reports its top page apart: only the way back from a chapter's end matters. */
    fun onPageSelected(page: ReaderPage) {
        if (atChapterEnd) onPageChanged(page)
    }

    fun onChapterEnd() {
        atChapterEnd = true
        update()
    }

    fun toggleMuted() {
        mutableState.update { it.copy(muted = !it.muted) }
        update()
    }

    /** The player went silent by itself: show the mute as on, so the controls match the silence. */
    private fun onSilenced() {
        if (state.value.muted) return
        mutableState.update { it.copy(muted = true) }
        update()
    }

    fun pause() = player.pause()

    fun resume() = player.resume()

    fun stop() = player.stop()

    /** One line per chapter: without it, a chapter that simply has no cues is indistinguishable
     *  from a chapter whose audio failed to resolve. */
    private fun logChapterAudio(page: ReaderPage) {
        val chapterId = page.chapter.chapter.id
        if (chapterId == loggedAudioForChapter) return
        loggedAudioForChapter = chapterId
        val keys = page.chapter.pages?.map { it.musicKey }.orEmpty()
        logcat {
            if (keys.all { it == null }) {
                "[BGM] no audio for ${page.chapter.chapter.name}"
            } else {
                val tracks = keys.filterNotNull().distinct().size
                val pages = keys.count { it != null }
                "[BGM] ${page.chapter.chapter.name}: $tracks tracks over $pages of ${keys.size} pages"
            }
        }
    }

    private fun trackOf(page: ReaderPage): BgmTrack? =
        page.musicFile?.let(BgmTrack::downloaded) ?: source()?.let { BgmTrack.online(page, it.id) }
}
