package neiro.downloads

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.TopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.kanade.presentation.more.settings.widget.TextPreferenceWidget
import eu.kanade.tachiyomi.ui.home.DownloadsRoute
import mihon.core.metro.metroGraph
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Download
import neiro.home.isCurrentTab
import neiro.look.LocalLook
import neiro.look.Look
import neiro.look.dotted
import neiro.look.line.LineThin
import neiro.look.lookColors
import neiro.setup.ActionLine
import neiro.setup.Need
import neiro.setup.NeedLine
import neiro.setup.currentNeeds
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource

/** The queue screen's [bar] with the line of [page] under it, which stays with the bar as the list scrolls. */
fun withQueueLine(
    page: QueuePage,
    scroll: TopAppBarState,
    bar: @Composable () -> Unit,
): @Composable (TopAppBarScrollBehavior) -> Unit = {
    Column {
        bar()
        val isOver by remember(scroll) { derivedStateOf { scroll.overlappedFraction > 0.01f } }
        val rule = lookColors.rule.takeIf { LocalLook.current == Look.LINE }
        val ground = if (LocalLook.current == Look.MATERIAL) {
            val scheme = MaterialTheme.colorScheme
            animateColorAsState(if (isOver) scheme.surfaceContainer else scheme.surface, label = "bar").value
        } else {
            lookColors.bg
        }
        Box(
            Modifier.drawBehind {
                if (size.height == 0f) return@drawBehind
                // The bar's own line under it moves down with this
                val over = LineThin.toPx()
                drawRect(ground, Offset(0f, -over), size.copy(height = size.height + over))
                if (rule != null && isOver) {
                    drawRect(rule, Offset(0f, size.height - over), size.copy(height = over))
                }
            },
        ) { QueueLine(page.status) }
    }
    QueueInSight()
}

/** Goes on what is level with a source's heading, which has more room over it than under it. */
@Composable
fun besideHeading(): Modifier = when (LocalLook.current) {
    Look.LINE -> Modifier.offset(y = 6.dp)
    Look.CUT -> Modifier.offset(y = 8.dp)
    Look.MATERIAL -> Modifier
}

/** What the queue waits for and what helps; nothing while it runs. */
@Composable
internal fun QueueLine(status: QueueStatus?) {
    val context = LocalContext.current
    val needs = currentNeeds()
    val wait = (status as? QueueStatus.Waiting)?.wait
    val need = when {
        status == QueueStatus.Empty -> needs.find { it == Need.FolderGone }
        wait == QueueWait.FOLDER -> Need.FolderGone
        wait == QueueWait.SPACE -> Need.NoSpace
        wait == QueueWait.MOVE -> needs.find { it is Need.Moving } ?: Need.Moving(0f)
        wait == QueueWait.MOVE_STUCK -> needs.find { it is Need.NotMoved } ?: Need.NotMoved(null)
        else -> null
    }
    if (need != null) return key(status) { NeedLine(need, isSaid = true) }
    val text = status?.text ?: return
    val manager = remember { context.metroGraph<QueueSightsGraph>().queueSights.manager }
    val isWifi = wait == QueueWait.WIFI
    ActionLine(
        text = stringResource(text),
        action = when {
            isWifi -> stringResource(MR.strings.neiro_queue_use_mobile_data)
            status == QueueStatus.MobileData -> stringResource(MR.strings.migrationListScreen_exitDialog_stopLabel)
            else -> null
        },
        onClick = { if (isWifi) manager.useMobileData() else manager.stopMobileData() },
        isSaid = true,
    )
}

/** While the queue is what the user looks at, nothing else tells of it. */
@Composable
private fun QueueInSight() {
    val context = LocalContext.current
    val queue = remember { context.metroGraph<QueueSightsGraph>().queueSights.queue }
    val isHere = isCurrentTab(DownloadsRoute)
    LifecycleResumeEffect(isHere) {
        if (isHere) queue.seen(true)
        onPauseOrDispose { if (isHere) queue.seen(false) }
    }
}

/** The queue's row in More, in place of Mihon's; always true. */
@Composable
fun queueRow(onClick: () -> Unit): Boolean {
    val context = LocalContext.current
    val sights = remember { context.metroGraph<QueueSightsGraph>().queueSights }
    val now = sights.now.collectAsStateWithLifecycle().value
    TextPreferenceWidget(
        title = stringResource(MR.strings.label_download_queue),
        subtitle = now?.let { queueText(it) },
        icon = MaterialSymbols.Rounded.Download,
        onPreferenceClick = onClick,
    )
    return true
}

@Composable
internal fun queueText(now: QueueSights.Now): String? = listOfNotNull(
    now.status.text?.let { stringResource(it) },
    now.pending.takeIf { it > 0 }?.let { pluralStringResource(MR.plurals.download_queue_summary, it, it) },
    now.failed.takeIf { it > 0 }?.let { stringResource(MR.strings.neiro_updates_failed_count, it) },
).dotted().ifEmpty { null }
