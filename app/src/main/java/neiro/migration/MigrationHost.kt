package neiro.migration

import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import neiro.downloads.DownloadFolderHost
import neiro.match.MatchSheetHost
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import java.text.NumberFormat

/**
 * The pill over whatever screen is open with the progress of a migration's or a match's file work and the result it
 * ends with, the Match sheet ([MatchSheetHost]), and the one recovery sweep after app start
 * ([DownloadFiles.sweepOnce]), and the prompt for a download folder ([DownloadFolderHost]). Composed by MainActivity.
 */
@Composable
fun MigrationHost() {
    val messages = remember { migrationGraph().migrationMessages }
    ResultPill(messages)
    MatchSheetHost()
    DownloadFolderHost()
    LaunchedEffect(Unit) { migrationGraph().downloadFiles.sweepOnce() }
}

/** Room under the pill for the bottom bar or a screen's floating button (the series page's Start). */
private val PillLift = 80.dp

/** How long a line shows, unless the user's accessibility settings ask for longer; one with an action, as a snackbar's. */
private const val SHOWN_MILLIS = 4_000L
private const val SHOWN_WITH_ACTION_MILLIS = 10_000L

/**
 * The lines migrations end with ("148 downloads moved"), one after another, in a pill above the bottom bar and
 * floating buttons; while a migration moves files, its progress instead ("Moving downloads · 120/400"). A line's time
 * only runs while the screen is in front, and one cut short by the screen going away shows again on the next.
 */
@Composable
private fun ResultPill(requests: MigrationMessages) {
    var shown by remember { mutableStateOf<MigrationMessage?>(null) }
    var visible by remember { mutableStateOf(false) }
    val progress by requests.progress.collectAsState()
    val moving = progress?.let { progressText(it) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val accessibility = LocalAccessibilityManager.current
    LaunchedEffect(requests, lifecycle) {
        suspend fun show(message: MigrationMessage) {
            lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.RESUMED) }
            requests.interrupted = message
            shown = message
            visible = true
            val shownFor = if (message.action != null) SHOWN_WITH_ACTION_MILLIS else SHOWN_MILLIS
            var left = accessibility?.calculateRecommendedTimeoutMillis(
                originalTimeoutMillis = shownFor,
                containsText = true,
                containsControls = message.action != null,
            ) ?: shownFor
            while (left > 0) {
                lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.RESUMED) }
                val began = SystemClock.uptimeMillis()
                withTimeoutOrNull(left) { lifecycle.currentStateFlow.first { !it.isAtLeast(Lifecycle.State.RESUMED) } }
                left -= SystemClock.uptimeMillis() - began
            }
            requests.interrupted = null
            visible = false
            delay(300)
        }
        requests.interrupted?.let { show(it) }
        for (message in requests.messages) show(message)
    }
    Box(modifier = Modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = visible || moving != null,
            enter = fadeIn() + slideInVertically { it / 2 },
            exit = fadeOut() + slideOutVertically { it / 2 },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, bottom = PillLift),
        ) {
            val message = moving ?: shown ?: return@AnimatedVisibility
            Pill(message, onAction = { visible = false })
        }
    }
}

@Composable
private fun progressText(progress: MoveProgress): MigrationMessage {
    val label = stringResource(
        when (progress.kind) {
            MoveKind.MOVE -> MR.strings.neiro_migration_moving
            MoveKind.COPY -> MR.strings.neiro_migration_copying
            MoveKind.MATCH -> MR.strings.neiro_match_matching
        },
    )
    val numbers = remember { NumberFormat.getIntegerInstance() }
    return MigrationMessage("$label · ${numbers.format(progress.done)}/${numbers.format(progress.total)}")
}

@Composable
private fun Pill(message: MigrationMessage, onAction: () -> Unit) {
    val colours = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier
            .widthIn(max = 560.dp)
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite },
        shape = RoundedCornerShape(24.dp),
        color = colours.inverseSurface,
        contentColor = colours.inverseOnSurface,
        shadowElevation = 6.dp,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .heightIn(min = 48.dp)
                .padding(horizontal = 20.dp, vertical = 6.dp),
        ) {
            val parts = message.text.split(" · ")
            Text(
                text = buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = FontWeight.Medium)) { append(parts.first()) }
                    parts.drop(1).forEach { part ->
                        withStyle(SpanStyle(color = colours.inverseOnSurface.copy(alpha = 0.75f))) {
                            append("   ")
                            append(part)
                        }
                    }
                },
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            val action = message.action ?: return@Row
            TextButton(
                onClick = {
                    action.onClick()
                    onAction()
                },
                colors = ButtonDefaults.textButtonColors(contentColor = colours.inversePrimary),
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(text = action.label, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}
