package neiro.gestures

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import eu.kanade.tachiyomi.ui.home.HomeRoute
import eu.kanade.tachiyomi.ui.home.TopLevelRoute
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import mihon.core.metro.metroGraph
import neiro.home.HomeGraph
import neiro.home.HomeReader
import neiro.look.Hold
import neiro.look.rememberLookChange
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import kotlin.time.Duration.Companion.seconds

/** What holding each tab does, null for nothing or when switched off. [onTab] is a tap on one. */
@Composable
internal fun rememberTabHolds(
    onTab: (TopLevelRoute) -> Unit,
    onCategories: () -> Unit,
    onSearch: () -> Unit,
): (TopLevelRoute) -> Hold? {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val home = remember { context.metroGraph<HomeGraph>().homeData }
    val changeLook = rememberLookChange()
    val onHome: () -> Unit = {
        scope.launch {
            val series = withTimeoutOrNull(3.seconds) { home.next() }
            if (series == null) onTab(HomeRoute) else HomeReader.open(context, series, image = null, frame = null)
        }
    }
    val holds = TabGesture.entries.associate { gesture ->
        val isOn by remember(gesture) { GesturePreferences.instance.holdTab(gesture) }.collectAsState()
        val run = when (gesture) {
            TabGesture.HOME -> onHome
            TabGesture.LIBRARY -> onCategories
            TabGesture.BROWSE -> onSearch
            TabGesture.MORE -> ({ changeLook(null) })
            TabGesture.UPDATES, TabGesture.HISTORY -> null
        }
        gesture.tab to gesture.hold?.let { does -> run?.takeIf { isOn }?.let { Hold(stringResource(does), it) } }
    }
    return holds::get
}
