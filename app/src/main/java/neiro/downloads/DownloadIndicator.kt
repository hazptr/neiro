package neiro.downloads

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.components.DropdownMenu
import eu.kanade.presentation.components.DropdownMenuItem
import eu.kanade.presentation.manga.components.ChapterDownloadAction
import eu.kanade.tachiyomi.data.download.model.Download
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

/**
 * A chapter's download, as the look draws it: what is waiting stands still, what is running fills with it, what is done
 * gets its tick. In place of Mihon's, with the same touches and menus; always true.
 */
@Composable
fun downloadIndicator(
    enabled: Boolean,
    state: Download.State,
    progress: () -> Int,
    onClick: (ChapterDownloadAction) -> Unit,
    modifier: Modifier,
): Boolean {
    var isMenuOpen by remember { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current
    val hasMenu = state != Download.State.NOT_DOWNLOADED && state != Download.State.ERROR
    Box(
        modifier = modifier.size(TOUCH).combinedClickable(
            interactionSource = null,
            indication = ripple(bounded = false, radius = TOUCH / 2),
            enabled = enabled,
            role = Role.Button,
            onLongClick = {
                when (state) {
                    Download.State.NOT_DOWNLOADED -> onClick(ChapterDownloadAction.START_NOW)
                    Download.State.QUEUE, Download.State.DOWNLOADING -> onClick(ChapterDownloadAction.CANCEL)
                    Download.State.DOWNLOADED -> isMenuOpen = true
                    Download.State.ERROR -> onClick(ChapterDownloadAction.START)
                }
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            },
            onClick = { if (hasMenu) isMenuOpen = true else onClick(ChapterDownloadAction.START) },
        ),
        contentAlignment = Alignment.Center,
    ) {
        if (state == Download.State.ERROR) {
            Icon(
                imageVector = MaterialSymbols.Rounded.Error,
                contentDescription = stringResource(MR.strings.chapter_error),
                modifier = Modifier.size(MARK),
                tint = MaterialTheme.colorScheme.error,
            )
        } else {
            Mark(state, if (state == Download.State.DOWNLOADING) progress() / 100f else 0f)
        }
        if (!hasMenu) return@Box
        DropdownMenu(expanded = isMenuOpen, onDismissRequest = { isMenuOpen = false }) {
            val choose = { action: ChapterDownloadAction ->
                onClick(action)
                isMenuOpen = false
            }
            if (state == Download.State.DOWNLOADED) {
                DropdownMenuItem(
                    text = { Text(stringResource(MR.strings.action_delete)) },
                    icon = MaterialSymbols.Rounded.Delete,
                    onClick = { choose(ChapterDownloadAction.DELETE) },
                )
            } else {
                DropdownMenuItem(
                    text = { Text(stringResource(MR.strings.action_start_downloading_now)) },
                    icon = MaterialSymbols.Rounded.Download,
                    onClick = { choose(ChapterDownloadAction.START_NOW) },
                )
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

@Composable
private fun Mark(state: Download.State, share: Float) {
    val step = when (state) {
        Download.State.QUEUE -> DownloadStep.WAITS
        Download.State.DOWNLOADING -> DownloadStep.RUNS
        Download.State.DOWNLOADED -> DownloadStep.DONE
        else -> DownloadStep.NONE
    }
    val said = stringResource(
        when (step) {
            DownloadStep.NONE -> MR.strings.manga_download
            DownloadStep.WAITS, DownloadStep.RUNS -> MR.strings.ext_downloading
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
