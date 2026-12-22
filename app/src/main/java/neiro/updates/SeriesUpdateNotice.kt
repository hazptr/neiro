package neiro.updates

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import eu.kanade.tachiyomi.ui.manga.MangaViewModel
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import mihon.core.navigation.LocalNavigator
import mihon.core.navigation.MigrationConfigRoute
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Error
import mihon.icons.materialsymbols.rounded.Refresh
import mihon.icons.materialsymbols.rounded.SwapCalls
import mihon.icons.materialsymbols.rounded.UpdateDisabled
import neiro.related.ExistingOnly
import tachiyomi.domain.manga.model.Manga
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource

/**
 * On a library series' page, what its latest library update ran into: the error with Retry (and Migrate once it keeps
 * failing), or why it was skipped with Update anyway. Both refresh the page as a pull does, which ends the notice when
 * it works.
 */
@Composable
fun SeriesUpdateNotice(manga: Manga) {
    val result by produceState<SeriesResult?>(null, manga.id) {
        val store = updatesGraph().updateStore
        store.observe { store.last(manga.id) }.collect { value = it }
    }
    val shown = result?.takeIf {
        manga.favorite && it.mangaId == manga.id &&
            (it.status == SeriesStatus.Failed || it.status == SeriesStatus.Skipped)
    }
    // Keeps its text while it closes
    var last by remember(manga.id) { mutableStateOf<SeriesResult?>(null) }
    if (shown != null && last != shown) last = shown
    val owner = LocalViewModelStoreOwner.current
    val page = remember(owner, shown != null) {
        owner?.let { runCatching { ViewModelProvider.create(it, ExistingOnly)[MangaViewModel::class] }.getOrNull() }
    }
    val refreshing by remember(page) {
        page?.state?.map { (it as? MangaViewModel.State.Success)?.isRefreshingData == true } ?: flowOf(false)
    }.collectAsState(initial = false)
    val refresh = { page?.fetchAllFromSource() ?: Unit }
    AnimatedVisibility(
        visible = shown != null,
        enter = fadeIn() + expandVertically(),
        exit = fadeOut() + shrinkVertically(),
    ) {
        last?.let {
            if (it.status ==
                SeriesStatus.Failed
            ) {
                Failed(it, !refreshing, refresh)
            } else {
                Skipped(it, !refreshing, refresh)
            }
        }
    }
}

@Composable
private fun Failed(result: SeriesResult, enabled: Boolean, onRetry: () -> Unit) {
    val navigator = LocalNavigator.current
    val times = result.failures
    Notice(
        icon = MaterialSymbols.Rounded.Error,
        tint = MaterialTheme.colorScheme.error,
        label = if (times > 1) {
            pluralStringResource(MR.plurals.neiro_updates_failed_times, times, times)
        } else {
            stringResource(MR.strings.neiro_updates_filter_failed)
        },
        count = times.takeIf { it > 1 },
        text = errorText(result.detail),
    ) {
        if (times >= UpdateModel.KEEPS_FAILING) {
            NoticeButton(MaterialSymbols.Rounded.SwapCalls, stringResource(MR.strings.action_migrate)) {
                navigator.push(MigrationConfigRoute(listOf(result.mangaId)))
            }
        }
        NoticeButton(MaterialSymbols.Rounded.Refresh, stringResource(MR.strings.action_retry), enabled, onRetry)
    }
}

@Composable
private fun Skipped(result: SeriesResult, enabled: Boolean, onUpdate: () -> Unit) {
    Notice(
        icon = MaterialSymbols.Rounded.UpdateDisabled,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        label = stringResource(MR.strings.neiro_updates_filter_skipped),
        count = null,
        text = stringResource(MR.strings.neiro_updates_skipped_because, skipText(result.detail)),
    ) {
        NoticeButton(
            MaterialSymbols.Rounded.Refresh,
            stringResource(MR.strings.neiro_updates_update_anyway),
            enabled,
            onUpdate,
        )
    }
}

/** One line: [icon], how many times ([count]), and [text], which a tap opens when it is longer. */
@Composable
private fun Notice(
    icon: ImageVector,
    tint: Color,
    label: String,
    count: Int?,
    text: String,
    buttons: @Composable RowScope.() -> Unit,
) {
    var open by rememberSaveable(text) { mutableStateOf(false) }
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides BUTTON) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { open = !open }
                .heightIn(min = BUTTON)
                .padding(start = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(18.dp))
            if (count != null) {
                Text(
                    text = "×$count",
                    style = MaterialTheme.typography.labelMedium,
                    color = tint,
                    // The icon's label says it
                    modifier = Modifier.padding(start = 4.dp).clearAndSetSemantics {},
                )
            }
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = if (open) Int.MAX_VALUE else 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).animateContentSize().padding(horizontal = 8.dp),
            )
            buttons()
        }
    }
}

@Composable
private fun NoticeButton(icon: ImageVector, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(BUTTON)) {
        Icon(icon, contentDescription = label, modifier = Modifier.size(20.dp))
    }
}

private val BUTTON = 40.dp
