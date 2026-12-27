package neiro.reader

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.lifecycleScope
import eu.kanade.domain.manga.model.readingMode
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import eu.kanade.tachiyomi.ui.reader.setting.ReadingMode
import eu.kanade.tachiyomi.ui.reader.viewer.Viewer
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import mihon.core.metro.metroGraph
import neiro.home.PageShot
import neiro.home.SavedPage
import tachiyomi.core.common.preference.Preference
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/** The name of [mode]; of a series' default, while that is Automatic, with the mode it came to, [automatic]. */
@Composable
internal fun modeName(mode: ReadingMode, automatic: ReadingMode?): String =
    if (mode == ReadingMode.DEFAULT && automatic != null) {
        "${stringResource(MR.strings.zoom_start_automatic)}: ${stringResource(automatic.stringRes)}"
    } else {
        stringResource(mode.stringRes)
    }

/** The setting, [AutomaticMode.choice]. */
@Composable
internal fun defaultModeChoice(): Preference<Int> {
    val context = LocalContext.current
    return remember { context.metroGraph<AutomaticModeGraph>().automaticMode.choice }
}

/** The names of its values. */
@Composable
internal fun defaultModes(): Map<Int, String> = ReadingMode.entries.associate { mode ->
    mode.flagValue to stringResource(
        if (mode == ReadingMode.DEFAULT) MR.strings.zoom_start_automatic else mode.stringRes,
    )
}

object AutomaticModeSwitch {

    /**
     * From `ReaderActivity.onCreate`: calls [remake] for the series' pages to show in another mode, once Automatic has
     * come to one, on the page [viewer] is at.
     */
    fun watch(activity: ReaderActivity, viewer: () -> Viewer?, remake: () -> Unit) {
        activity.viewModel.state
            .filter { it.manga != null }
            .map { it.automaticMode }
            .distinctUntilChanged()
            .drop(1)
            .onEach {
                val state = activity.viewModel.state.value
                if (state.manga?.readingMode?.toInt() != ReadingMode.DEFAULT.flagValue) return@onEach
                state.currentChapter?.let { chapter ->
                    // What counts as read in a strip can be further down than what is being read
                    viewer()?.let { PageShot.topOf(it, chapter) }
                        ?.let { chapter.requestedPage = pageAt(it, chapter.pages.orEmpty().size) }
                }
                remake()
            }
            .launchIn(activity.lifecycleScope)
    }

    /** The page, by index, for a strip with [top] at the top of the screen: the one after it when most of it is gone. */
    internal fun pageAt(top: SavedPage.StripTop, pages: Int): Int =
        if (top.offset > 0.5 && top.page + 1 < pages) top.page + 1 else top.page
}
