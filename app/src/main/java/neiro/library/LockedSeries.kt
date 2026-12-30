package neiro.library

import android.app.Activity
import android.os.Build
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import eu.kanade.presentation.components.AppBar
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.launch
import mihon.core.metro.metroGraph
import mihon.core.navigation.LocalNavigator
import mihon.core.navigation.MangaNotesRoute
import mihon.core.navigation.MangaRoute
import mihon.core.navigation.MigrateSearchRoute
import mihon.core.navigation.MigrationConfigRoute
import mihon.core.navigation.MigrationListRoute
import mihon.core.navigation.Navigator
import mihon.core.navigation.TrackInfoDialogRoute
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Lock
import neiro.explorer.DownloadsExplorerRoute
import neiro.explorer.ExplorerSeriesRoute
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.stringResource

/**
 * Keeps the series locked views hide off screen wherever they are opened from: a series page opened directly (a link,
 * a shortcut, a notification, a search result) asks to unlock its views first ([Gate]), the pages of a series that
 * gets hidden close when the views lock again ([PopOnRelock]), and so does its reader ([guardReader]).
 */
object LockedSeries {

    /**
     * [content], the series page of [mangaId], while the series isn't hidden. Opened for a hidden series, a locked page
     * that asks to unlock it; hidden after it showed (the views locked again, [PopOnRelock] closes it), an empty page;
     * until the locks are read, a page with only a way back.
     */
    @Composable
    fun Gate(mangaId: Long, content: @Composable () -> Unit) {
        val hidden by remember(mangaId) { HiddenSeries.hidden.map { mangaId in it }.distinctUntilChanged() }
            .collectAsState(initial = remember(mangaId) { HiddenSeries.hiddenOrNull(mangaId) })
        // Whether the page showed the series: no prompt for it after that
        val shown = remember(mangaId) { BooleanArray(1) }
        when (hidden) {
            false -> {
                shown[0] = true
                content()
            }

            true -> if (shown[0]) Surface(Modifier.fillMaxSize()) {} else LockedPage(mangaId)

            null -> EmptyPage {}
        }
    }

    @Composable
    private fun LockedPage(mangaId: Long) {
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val locks = remember { context.metroGraph<ViewLocksGraph>().viewLocks }
        fun unlock() {
            val activity = context.fragmentActivity() ?: return
            // The prompt goes with the page (scope cancelled)
            scope.launch {
                locks.unlockSeries(activity, mangaId, context.stringResource(MR.strings.neiro_series_unlock))
            }
        }
        LaunchedEffect(mangaId) { unlock() }
        EmptyPage {
            Icon(
                imageVector = MaterialSymbols.Rounded.Lock,
                contentDescription = null,
                modifier = Modifier.size(48.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(stringResource(MR.strings.neiro_view_locked), style = MaterialTheme.typography.titleMedium)
            Button(onClick = ::unlock) { Text(stringResource(MR.strings.neiro_series_unlock)) }
        }
    }

    /** A page with an app bar that goes back, and [content] in its middle. */
    @Composable
    private fun EmptyPage(content: @Composable ColumnScope.() -> Unit) {
        val navigator = LocalNavigator.current
        Scaffold(
            topBar = { AppBar(title = null, navigateUp = { navigator.pop() }, scrollBehavior = it) },
        ) { padding ->
            Column(
                modifier = Modifier.fillMaxSize().padding(padding),
                verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
                content = content,
            )
        }
    }

    /** Goes back to the start when the views lock again over a series some open page shows. */
    @Composable
    fun PopOnRelock(navigator: Navigator) {
        LaunchedEffect(navigator) {
            HiddenSeries.hidden
                .runningFold(null as Pair<Set<Long>, Set<Long>>?) { last, now -> (last?.second ?: now) to now }
                .collect { change ->
                    val (before, now) = change ?: return@collect
                    val newlyHidden = now - before
                    if (newlyHidden.isEmpty()) return@collect
                    if (navigator.routes.any { route -> seriesOf(route).any(newlyHidden::contains) }) {
                        navigator.popToRoot()
                    }
                }
        }
    }

    /** The series a page shows, by id. */
    private fun seriesOf(route: Any): List<Long> = when (route) {
        is MangaRoute -> listOf(route.mangaId)
        is MangaNotesRoute -> listOf(route.mangaId)
        is TrackInfoDialogRoute -> listOf(route.mangaId)
        is MigrateSearchRoute -> listOf(route.mangaId)
        is MigrationConfigRoute -> route.mangaIds
        is MigrationListRoute -> route.mangaIds
        is DownloadsExplorerRoute -> listOfNotNull(route.mangaId)
        is ExplorerSeriesRoute -> listOfNotNull(route.mangaId)
        else -> emptyList()
    }

    /**
     * Closes the reader [activity] reading the series [mangaId] while it is hidden: at once when opened for one (with a
     * toast), and when the views lock again. Until the locks are read a plain cover hides it and takes its touches.
     */
    fun guardReader(activity: ComponentActivity, mangaId: Long) {
        if (mangaId < 0) return
        val decor = activity.window.decorView as ViewGroup
        val cover = if (HiddenSeries.isHidden(mangaId)) readerCover(activity).also(decor::addView) else null
        var shown = false
        HiddenSeries.hidden
            .map { mangaId in it }
            .distinctUntilChanged()
            .onEach { hidden ->
                if (hidden) {
                    if (!shown) activity.toast(MR.strings.neiro_view_locked)
                    activity.finish()
                } else {
                    shown = true
                    cover?.let(decor::removeView)
                }
            }
            .launchIn(activity.lifecycleScope)
    }

    /** A view in the window's background colour over the whole reader, taking every touch. */
    private fun readerCover(activity: Activity): View = View(activity).apply {
        val background = TypedValue()
        activity.theme.resolveAttribute(android.R.attr.colorBackground, background, true)
        setBackgroundColor(background.data)
        isClickable = true
        isFocusable = true
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    }
}

/** Keeps the views' content out of the recent apps screen while any view is unlocked. */
object ViewLockScreen {

    /**
     * Mihon's secure-screen setting [secure] for [activity], with the views' locks: while a view is unlocked the recent
     * apps screen shows no snapshot of it (Android 13 and later), or the window is secure (before).
     */
    fun secure(activity: Activity, secure: Flow<Boolean>): Flow<Boolean> {
        val open = ViewLocks.instance.anyOpen
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            combine(secure, open) { secureScreen, anyOpen ->
                activity.setRecentsScreenshotEnabled(!anyOpen)
                secureScreen
            }
        } else {
            combine(secure, open) { secureScreen, anyOpen -> secureScreen || anyOpen }
        }
    }
}
