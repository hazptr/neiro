package neiro.downloads

import android.app.Application
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.kanade.presentation.components.DropdownMenu
import eu.kanade.presentation.components.DropdownMenuItem
import eu.kanade.presentation.manga.components.ChapterDownloadAction
import eu.kanade.tachiyomi.data.download.model.Download
import kotlinx.coroutines.launch
import mihon.core.metro.metroGraph
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Close
import mihon.icons.materialsymbols.rounded.Delete
import mihon.icons.materialsymbols.rounded.Download
import mihon.icons.materialsymbols.rounded.Error
import neiro.look.DownloadStep
import neiro.look.appLook
import neiro.look.downloadMark
import neiro.look.lookColors
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.SECONDARY_ALPHA
import tachiyomi.presentation.core.i18n.stringResource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * A chapter's download, as the look draws it: what is waiting stands still, what is running fills with it, what is done
 * gets its tick. In place of Mihon's, with the same touches and menus; always true. With its [chapterId] the menu says why
 * it waits or failed.
 */
@Composable
fun downloadIndicator(
    enabled: Boolean,
    state: Download.State,
    progress: () -> Int,
    onClick: (ChapterDownloadAction) -> Unit,
    modifier: Modifier,
    chapterId: Long? = null,
): Boolean {
    var isMenuOpen by remember { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current
    val isFailed = state == Download.State.ERROR
    val hasMenu = state != Download.State.NOT_DOWNLOADED && (!isFailed || chapterId != null)
    val why = if (chapterId == null) null else whyNot(chapterId, state)
    Box(
        modifier = modifier.size(TOUCH).combinedClickable(
            interactionSource = null,
            indication = ripple(bounded = false, radius = TOUCH / 2),
            enabled = enabled,
            role = Role.Button,
            onLongClickLabel = if (isFailed && hasMenu) stringResource(MR.strings.neiro_browse_details) else null,
            onLongClick = {
                when (state) {
                    Download.State.NOT_DOWNLOADED -> onClick(ChapterDownloadAction.START_NOW)
                    Download.State.QUEUE, Download.State.DOWNLOADING -> onClick(ChapterDownloadAction.CANCEL)
                    Download.State.DOWNLOADED -> isMenuOpen = true
                    Download.State.ERROR -> if (hasMenu) isMenuOpen = true else onClick(ChapterDownloadAction.START)
                }
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            },
            onClick = { if (hasMenu && !isFailed) isMenuOpen = true else onClick(ChapterDownloadAction.START) },
        ),
        contentAlignment = Alignment.Center,
    ) {
        if (isFailed) {
            Icon(
                imageVector = MaterialSymbols.Rounded.Error,
                contentDescription = why?.let { "${stringResource(MR.strings.neiro_updates_failed)}: ${it.text}" }
                    ?: stringResource(MR.strings.chapter_error),
                modifier = Modifier.size(MARK),
                tint = MaterialTheme.colorScheme.error,
            )
        } else {
            Mark(state, if (state == Download.State.DOWNLOADING) progress() / 100f else 0f, why?.text)
        }
        if (!hasMenu) return@Box
        DropdownMenu(expanded = isMenuOpen, onDismissRequest = { isMenuOpen = false }) {
            val choose = { action: ChapterDownloadAction ->
                onClick(action)
                isMenuOpen = false
            }
            if (isFailed) {
                why?.let { MenuFact(it.text, MaterialTheme.colorScheme.error, maxLines = 6) }
                FailedItems(
                    site = remember { chapterId?.let(::siteOf) },
                    onRetry = { onClick(ChapterDownloadAction.START) },
                    onRemove = { onClick(ChapterDownloadAction.CANCEL) },
                ) { isMenuOpen = false }
            } else if (state == Download.State.DOWNLOADED) {
                DropdownMenuItem(
                    text = { Text(stringResource(MR.strings.action_delete)) },
                    icon = MaterialSymbols.Rounded.Delete,
                    onClick = { choose(ChapterDownloadAction.DELETE) },
                )
            } else {
                why?.let { MenuFact(it.text, lookColors.mid) }
                if (chapterId != null && why?.isForWifi == true) {
                    DropdownMenuItem(
                        text = { Text(stringResource(MR.strings.neiro_queue_use_mobile_data)) },
                        icon = MaterialSymbols.Rounded.Download,
                        onClick = {
                            isMenuOpen = false
                            sights().run { scope.launch { manager.useMobileData(chapterId) } }
                        },
                    )
                } else {
                    DropdownMenuItem(
                        text = { Text(stringResource(MR.strings.action_start_downloading_now)) },
                        icon = MaterialSymbols.Rounded.Download,
                        onClick = { choose(ChapterDownloadAction.START_NOW) },
                    )
                }
                DropdownMenuItem(
                    text = { Text(stringResource(MR.strings.action_cancel)) },
                    icon = MaterialSymbols.Rounded.Close,
                    onClick = { choose(ChapterDownloadAction.CANCEL) },
                )
            }
        }
    }
    return true
}

/** What a menu says over its items. */
@Composable
private fun MenuFact(text: String, color: Color, maxLines: Int = 2) = Text(
    text = text,
    modifier = Modifier.widthIn(max = 280.dp).padding(horizontal = 16.dp, vertical = 8.dp),
    color = color,
    style = MaterialTheme.typography.bodySmall,
    maxLines = maxLines,
    overflow = TextOverflow.Ellipsis,
)

private class WhyNot(val text: String, val isForWifi: Boolean = false)

/** Why the chapter in [state] isn't downloaded; null while it is, or waits only for those before it. */
@Composable
private fun whyNot(chapterId: Long, state: Download.State): WhyNot? {
    if (state != Download.State.QUEUE && state != Download.State.ERROR) return null
    val sights = remember { sights() }
    if (state == Download.State.ERROR) {
        val failures by sights.queue.failures.collectAsStateWithLifecycle()
        return WhyNot(failures[chapterId]?.takeIf { it.isNotBlank() } ?: stringResource(MR.strings.unknown_error))
    }
    val now by sights.now.collectAsStateWithLifecycle()
    val allowed by sights.queue.mobileData.collectAsStateWithLifecycle()
    val status = now?.status?.let {
        // For the others
        if (it == QueueStatus.MobileData && chapterId !in allowed) QueueStatus.Waiting(QueueWait.WIFI) else it
    }
    if (status == QueueStatus.MobileData) return null
    return status?.text?.let { WhyNot(stringResource(it), status == QueueStatus.Waiting(QueueWait.WIFI)) }
}

private fun sights() = Injekt.get<Application>().metroGraph<QueueSightsGraph>().queueSights

private fun siteOf(chapterId: Long) = sights().manager.getQueuedDownloadOrNull(chapterId)?.let(ChapterSite::of)

@Composable
private fun Mark(state: Download.State, share: Float, why: String?) {
    val step = when (state) {
        Download.State.QUEUE -> DownloadStep.WAITS
        Download.State.DOWNLOADING -> DownloadStep.RUNS
        Download.State.DOWNLOADED -> DownloadStep.DONE
        else -> DownloadStep.NONE
    }
    val said = why ?: stringResource(
        when (step) {
            DownloadStep.NONE -> MR.strings.manga_download
            DownloadStep.WAITS -> MR.strings.neiro_queue_queued
            DownloadStep.RUNS -> MR.strings.ext_downloading
            DownloadStep.DONE -> MR.strings.label_downloaded
        },
    )
    val mid = lookColors.mid
    Spacer(
        Modifier
            .size(MARK)
            .semantics {
                contentDescription = said
                if (step == DownloadStep.RUNS) progressBarRangeInfo = ProgressBarRangeInfo(share, 0f..1f)
            }
            .downloadMark(
                mark = appLook.downloadMark(),
                step = step,
                share = share,
                color = if (step == DownloadStep.NONE) mid.copy(alpha = SECONDARY_ALPHA) else mid,
            ),
    )
}

private val TOUCH = 40.dp
private val MARK = 24.dp
