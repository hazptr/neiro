package neiro.oldmusic

import android.content.Intent
import android.text.format.Formatter
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.util.Consumer
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.icerock.moko.resources.StringResource
import mihon.core.metro.metroGraph
import mihon.core.navigation.LocalNavigator
import mihon.core.navigation.MangaRoute
import neiro.explorer.DownloadsExplorerRoute
import neiro.look.SectionHeader
import neiro.look.dotted
import neiro.look.grouped
import neiro.look.lookMargin
import neiro.ui.SheetInset
import neiro.ui.TitledSheet
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.TextButton
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource

@Composable
private fun rememberOldMusic(): OldMusic {
    val context = LocalContext.current
    return remember { context.metroGraph<OldMusicGraph>().oldMusic }
}

/** Looks for old music once the app is open, and shows what couldn't be converted. */
@Composable
fun OldMusicHost() {
    val context = LocalContext.current
    val oldMusic = rememberOldMusic()
    LaunchedEffect(Unit) { oldMusic.watch() }

    val activity = context as? ComponentActivity
    DisposableEffect(activity) {
        fun take(intent: Intent?) {
            if (intent?.getBooleanExtra(OldMusicWorker.EXTRA_SHOW, false) != true) return
            intent.removeExtra(OldMusicWorker.EXTRA_SHOW)
            oldMusic.sheet.value = true
        }
        take(activity?.intent)
        val listener = Consumer<Intent> { take(it) }
        activity?.addOnNewIntentListener(listener)
        onDispose { activity?.removeOnNewIntentListener(listener) }
    }

    val isOpen by oldMusic.sheet.collectAsStateWithLifecycle()
    if (isOpen) FailedSheet(oldMusic)
}

@Composable
private fun FailedSheet(oldMusic: OldMusic) {
    val context = LocalContext.current
    val navigator = LocalNavigator.current
    val failed by oldMusic.failed.collectAsStateWithLifecycle(emptyList())
    LaunchedEffect(Unit) { OldMusicWorker.seen(context) }
    val leave = { oldMusic.sheet.value = false }
    TitledSheet(
        title = stringResource(MR.strings.neiro_old_music_failed),
        onDismissRequest = oldMusic::seen,
        action = {
            TextButton(
                onClick = {
                    leave()
                    oldMusic.retry()
                },
            ) {
                Text(stringResource(MR.strings.action_retry))
            }
        },
    ) {
        LazyColumn {
            failed.groupBy { it.reason }.toSortedMap().forEach { (reason, items) ->
                item {
                    SectionHeader(
                        "${stringResource(reason.title)} · ${grouped(items.size)}",
                        Modifier.padding(start = (SheetInset - lookMargin(16.dp)).coerceAtLeast(0.dp)),
                    ) {
                        if (reason == Reason.SPACE) {
                            TextButton(
                                onClick = {
                                    leave()
                                    navigator.push(DownloadsExplorerRoute())
                                },
                            ) {
                                Text(stringResource(MR.strings.neiro_explorer_manage))
                            }
                        }
                    }
                }
                items(items) { item ->
                    val open = item.mangaId?.let { id ->
                        {
                            leave()
                            navigator.push(MangaRoute(id))
                        }
                    }
                    FailedRow(item, open)
                }
            }
        }
    }
}

@Composable
private fun FailedRow(item: FailedChapter, onClick: (() -> Unit)?) {
    val context = LocalContext.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = onClick != null) { onClick?.invoke() }
            .heightIn(min = 56.dp)
            .padding(horizontal = SheetInset, vertical = 6.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            item.series,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val needed = item.needed.takeIf { it > 0 }?.let { Formatter.formatShortFileSize(context, it) }
        Text(
            listOfNotNull(item.title, needed).dotted(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private val Reason.title: StringResource
    get() = when (this) {
        Reason.SPACE -> MR.strings.neiro_old_music_space
        Reason.DAMAGED -> MR.strings.neiro_old_music_damaged
        Reason.WRITE -> MR.strings.neiro_old_music_write
    }

@Composable
internal fun oldMusicText(line: OldMusicLine): String = when (line) {
    is OldMusicLine.Ask -> pluralStringResource(MR.plurals.neiro_old_music_ask, line.chapters, line.chapters)
    is OldMusicLine.Running -> stringResource(MR.strings.neiro_old_music_converting, line.at, line.total)
    is OldMusicLine.Stopped -> stringResource(MR.strings.neiro_updates_stopped, line.at, line.total)
    is OldMusicLine.Failed -> stringResource(MR.strings.neiro_old_music_left, line.chapters)
    OldMusicLine.Lost -> stringResource(MR.strings.neiro_old_music_lost)
    OldMusicLine.NoFolder -> stringResource(MR.strings.neiro_old_music_lost)
}

internal val OldMusicLine.action: StringResource
    get() = when (this) {
        is OldMusicLine.Ask -> MR.strings.neiro_old_music_convert
        is OldMusicLine.Running -> MR.strings.migrationListScreen_exitDialog_stopLabel
        is OldMusicLine.Stopped -> MR.strings.neiro_updates_continue
        is OldMusicLine.Failed -> MR.strings.neiro_setup_show
        OldMusicLine.Lost -> MR.strings.action_retry
        OldMusicLine.NoFolder -> MR.strings.neiro_setup_choose
    }

internal fun OldMusic.settle(line: OldMusicLine) = when (line) {
    is OldMusicLine.Running -> stop()
    is OldMusicLine.Failed -> sheet.value = true
    OldMusicLine.NoFolder -> choose()
    is OldMusicLine.Ask, is OldMusicLine.Stopped, OldMusicLine.Lost -> convert()
}
