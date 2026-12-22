package neiro.updates

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.mapSaver
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.icerock.moko.resources.StringResource
import eu.kanade.presentation.manga.components.MangaCover
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.online.HttpSource
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.KeyboardArrowDown
import mihon.icons.materialsymbols.rounded.KeyboardArrowUp
import mihon.icons.materialsymbols.rounded.Public
import mihon.icons.materialsymbols.rounded.Refresh
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource

/** What the rows of a result list do. A past update's lists only open series, so the others are null there. */
internal class ResultActions(
    val open: (SeriesResult) -> Unit,
    val retry: ((List<SeriesResult>) -> Unit)? = null,
    val webView: ((HttpSource) -> Unit)? = null,
    /** Whether an update runs, so none can be started. */
    val busy: Boolean = false,
)

/** Which groups are open, by key: as the user left them, or else the small ones, by their size when first shown. */
@Stable
internal class Groups(toggled: Map<String, Boolean> = emptyMap()) {
    private val toggled = mutableStateMapOf<String, Boolean>().apply { putAll(toggled) }
    private val first = HashMap<String, Boolean>()

    fun isOpen(key: String, count: Int): Boolean = toggled[key] ?: first.getOrPut(key) { count <= OPEN_UP_TO }

    fun set(key: String, open: Boolean) {
        toggled[key] = open
    }

    companion object {
        /** A group with more series than this starts closed. */
        private const val OPEN_UP_TO = 3

        val Saver: Saver<Groups, *> = mapSaver(
            save = { it.toggled.toMap() },
            restore = { saved -> Groups(saved.mapValues { it.value as Boolean }) },
        )
    }
}

internal object UpdateLists {
    /** The failed series: a row per source with its series under it, by error when they differ. */
    fun LazyListScope.failures(
        list: List<SourceFailures>,
        sources: Map<Long, Source>,
        groups: Groups,
        actions: ResultActions,
    ) {
        list.forEach { group ->
            val key = "failed-${group.sourceId}"
            val open = groups.isOpen(key, group.count)
            item(key = key, contentType = "source") {
                val source = sources[group.sourceId]
                GroupRow(
                    title = sourceLabel(source, group.sourceId),
                    detail = listOfNotNull(
                        stringResource(MR.strings.neiro_updates_failed_count, group.count),
                        // Under the series' errors when there are several, or when the group shows its one
                        group.errors.singleOrNull()?.let { errorText(it.error) }.takeIf { !open || group.siteWide },
                    ).joinToString("\n"),
                    open = open,
                    onToggle = { groups.set(key, !open) },
                    modifier = Modifier.animateItem(),
                ) {
                    if (source is HttpSource && actions.webView != null) {
                        IconButton(onClick = { actions.webView.invoke(source) }) {
                            Icon(MaterialSymbols.Rounded.Public, stringResource(MR.strings.action_open_in_web_view))
                        }
                    }
                    RetryButton(MR.strings.neiro_updates_retry_source, group.series, actions)
                }
            }
            if (!open) return@forEach
            group.errors.forEachIndexed { index, error ->
                if (!group.siteWide) {
                    item(key = "$key-error-$index", contentType = "error") {
                        Text(
                            text = errorText(error.error),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                    }
                }
                items(error.series, key = { "failed-series-${it.mangaId}" }, contentType = { "series" }) { series ->
                    SeriesRow(
                        series = series,
                        detail = series.failures.takeIf { it > 1 }
                            ?.let { pluralStringResource(MR.plurals.neiro_updates_failed_times, it, it) },
                        action = MR.strings.action_retry,
                        actions = actions,
                        modifier = Modifier.animateItem(),
                    )
                }
            }
        }
    }

    /** The skipped series: a row per reason with its series under it. */
    fun LazyListScope.skips(
        list: List<SkipGroup>,
        groups: Groups,
        actions: ResultActions,
    ) {
        list.forEach { group ->
            val key = "skipped-${group.reason}"
            val open = groups.isOpen(key, group.series.size)
            item(key = key, contentType = "reason") {
                GroupRow(
                    title = skipText(group.reason),
                    detail = group.series.size.toString(),
                    open = open,
                    onToggle = { groups.set(key, !open) },
                    modifier = Modifier.animateItem(),
                ) {
                    RetryButton(MR.strings.neiro_updates_update_anyway, group.series, actions)
                }
            }
            if (open) {
                items(group.series, key = { "skipped-series-${it.mangaId}" }, contentType = { "series" }) { series ->
                    SeriesRow(
                        series = series,
                        detail = null,
                        action = MR.strings.neiro_updates_update_anyway,
                        actions = actions,
                        modifier = Modifier.animateItem(),
                    )
                }
            }
        }
    }
}

@Composable
internal fun errorText(error: String?): String =
    error?.takeIf { it.isNotBlank() } ?: stringResource(MR.strings.neiro_updates_no_error)

/** A stored skip reason's text. */
@Composable
internal fun skipText(reason: String?): String =
    SkipReason.of(reason)?.let { stringResource(it.label) } ?: reason
        ?: stringResource(MR.strings.neiro_updates_skipped)

/** A section's title with its [count], and what can be done with all of it. */
@Composable
internal fun SectionHeader(title: String, count: Int, action: (@Composable () -> Unit)? = null) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(start = 16.dp, end = 4.dp, top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "$title · $count",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        action?.invoke()
    }
}

/** Updates [series] again; not there where the list can't. */
@Composable
internal fun RetryAll(label: StringResource, series: List<SeriesResult>, actions: ResultActions) {
    val retry = actions.retry ?: return
    TextButton(onClick = { retry(series) }, enabled = !actions.busy) { Text(stringResource(label)) }
}

@Composable
private fun RetryButton(label: StringResource, series: List<SeriesResult>, actions: ResultActions) {
    val retry = actions.retry ?: return
    IconButton(onClick = { retry(series) }, enabled = !actions.busy) {
        Icon(MaterialSymbols.Rounded.Refresh, stringResource(label))
    }
}

@Composable
private fun GroupRow(
    title: String,
    detail: String,
    open: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    buttons: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .semantics {
                if (open) {
                    collapse { onToggle().let { true } }
                } else {
                    expand { onToggle().let { true } }
                }
            }
            .heightIn(min = 56.dp)
            .padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = if (open) {
                MaterialSymbols.Rounded.KeyboardArrowUp
            } else {
                MaterialSymbols.Rounded.KeyboardArrowDown
            },
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
        }
        buttons()
    }
}

/** A series, opened by a tap, with [action] on it when the list can update. */
@Composable
internal fun SeriesRow(
    series: SeriesResult,
    detail: String?,
    action: StringResource?,
    actions: ResultActions,
    modifier: Modifier = Modifier,
    detailColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable { actions.open(series) }
            .padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MangaCover.Square(data = series.cover, modifier = Modifier.height(48.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = series.title,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (detail != null) {
                Text(detail, style = MaterialTheme.typography.bodySmall, color = detailColor)
            }
        }
        if (action != null) RetryButton(action, listOf(series), actions)
    }
}
