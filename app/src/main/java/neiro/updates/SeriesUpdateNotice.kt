package neiro.updates

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import eu.kanade.tachiyomi.ui.manga.MangaViewModel
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import mihon.core.navigation.LocalNavigator
import mihon.core.navigation.MigrationConfigRoute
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
    val keepsFailing = result.failures >= UpdateModel.KEEPS_FAILING
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 8.dp),
    ) {
        Column(Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp)) {
            Text(
                text = if (keepsFailing) {
                    pluralStringResource(MR.plurals.neiro_updates_failed_times, result.failures, result.failures)
                } else {
                    stringResource(MR.strings.neiro_updates_filter_failed)
                },
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                text = errorText(result.detail),
                style = MaterialTheme.typography.bodySmall,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(end = 8.dp),
            )
            FlowRow(Modifier.align(Alignment.End)) {
                if (keepsFailing) {
                    TextButton(onClick = { navigator.push(MigrationConfigRoute(listOf(result.mangaId))) }) {
                        Text(stringResource(MR.strings.action_migrate))
                    }
                }
                TextButton(onClick = onRetry, enabled = enabled) { Text(stringResource(MR.strings.action_retry)) }
            }
        }
    }
}

@Composable
private fun Skipped(result: SeriesResult, enabled: Boolean, onUpdate: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(MR.strings.neiro_updates_skipped_because, skipText(result.detail)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onUpdate, enabled = enabled) {
            Text(stringResource(MR.strings.neiro_updates_update_anyway))
        }
    }
}
