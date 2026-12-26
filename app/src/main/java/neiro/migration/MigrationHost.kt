package neiro.migration

import android.os.SystemClock
import android.text.format.Formatter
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
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.withTimeoutOrNull
import mihon.core.navigation.LocalNavigator
import mihon.core.navigation.Navigator
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Close
import neiro.downloads.DownloadFolderHost
import neiro.look.LookChangeHost
import neiro.match.MatchSheetHost
import neiro.oldmusic.OldMusicHost
import neiro.setup.AskNotifications
import neiro.setup.needLineHeight
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import java.text.NumberFormat

/**
 * The pill over whatever screen is open with the progress of a migration's, a match's or a delete's file work and the
 * result it ends with, the Match sheet ([MatchSheetHost]), and the one recovery sweep after app start
 * ([DownloadFiles.sweepOnce]), the prompts for a download folder ([DownloadFolderHost]) and for notifications ([AskNotifications]), and a change of
 * look ([LookChangeHost]), and the conversion of old music ([OldMusicHost]). Composed by MainActivity.
 */
@Composable
fun MigrationHost() {
    val messages = remember { migrationGraph().migrationMessages }
    ResultPill(messages)
    MatchSheetHost()
    DownloadFolderHost()
    AskNotifications()
    LookChangeHost()
    OldMusicHost()
    LaunchedEffect(Unit) { migrationGraph().downloadFiles.sweepOnce() }
}

/** Room under the pill for the bottom bar or a screen's floating button (the series page's Start). */
private val PillLift = 80.dp

/**
 * The lines migrations end with ("148 downloads moved"), one after another, in a pill above the bottom bar and
 * floating buttons; while file work runs, its progress instead ("Moving downloads · 120/400", "Deleting downloads ·
 * 120/400 · 3.1 GB"). A line without an action shows for [PillTiming.SHOWN_MILLIS] (or the user's accessibility
 * timeout), its time running only while the screen is in front; one with an action stays until it's tapped, closed or
 * its screen is left. A line cut short by the activity going away shows again on the next.
 */
@Composable
private fun ResultPill(requests: MigrationMessages) {
    var shown by remember { mutableStateOf<MigrationMessage?>(null) }
    var visible by remember { mutableStateOf(false) }
    val progress by requests.progress.collectAsState()
    val moving = progress?.let { progressText(it) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val accessibility = LocalAccessibilityManager.current
    val navigator = LocalNavigator.current
    val dismissed = remember { Channel<Unit>(Channel.CONFLATED) }
    LaunchedEffect(requests, lifecycle) {
        val resumed = lifecycle.currentStateFlow.map { it.isAtLeast(Lifecycle.State.RESUMED) }
        suspend fun show(message: MigrationMessage) {
            resumed.first { it }
            requests.interrupted = message
            dismissed.tryReceive()
            shown = message
            visible = true
            PillTiming.await(
                timeout = PillTiming.timeout(message.action != null) {
                    accessibility?.calculateRecommendedTimeoutMillis(it, containsText = true) ?: it
                },
                resumed = resumed,
                route = snapshotFlow { navigator.current },
                dismissed = dismissed.receiveAsFlow(),
                now = SystemClock::uptimeMillis,
            )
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
                .padding(
                    start = 16.dp,
                    end = 16.dp,
                    bottom = PillLift + with(LocalDensity.current) { needLineHeight.intValue.toDp() },
                ),
        ) {
            val message = moving ?: shown ?: return@AnimatedVisibility
            Pill(message, navigator, onDismiss = { dismissed.trySend(Unit) })
        }
    }
}

/** How a shown line ends. */
internal enum class PillEnd { TIMEOUT, DISMISSED, NAVIGATED }

/** When the pill's result lines go. */
internal object PillTiming {

    /** How long a line without an action shows, as a short snackbar, unless accessibility settings ask for longer. */
    const val SHOWN_MILLIS = 4_000L

    /**
     * A line's time: [SHOWN_MILLIS] as [recommended] stretches it, or null for one with an action, which has none: it
     * stays until it's tapped, closed or its screen is left.
     */
    fun timeout(hasAction: Boolean, recommended: (Long) -> Long): Long? =
        if (hasAction) null else recommended(SHOWN_MILLIS)

    /**
     * Waits until a shown line ends: [dismissed] emits (its action or close was tapped), or its [timeout] ran out,
     * counted only while [resumed]; with no timeout, also when the [route] in front changes from the one it showed on.
     */
    suspend fun await(
        timeout: Long?,
        resumed: Flow<Boolean>,
        route: Flow<Any>,
        dismissed: Flow<Unit>,
        now: () -> Long,
    ): PillEnd = merge(
        dismissed.map { PillEnd.DISMISSED },
        if (timeout == null) {
            route.distinctUntilChanged().drop(1).map { PillEnd.NAVIGATED }
        } else {
            flow {
                var left = timeout
                while (left > 0) {
                    resumed.first { it }
                    val began = now()
                    withTimeoutOrNull(left) { resumed.first { !it } }
                    left -= now() - began
                }
                emit(PillEnd.TIMEOUT)
            }
        },
    ).first()
}

@Composable
private fun progressText(progress: MoveProgress): MigrationMessage {
    val label = stringResource(
        when (progress.kind) {
            MoveKind.MOVE -> MR.strings.neiro_migration_moving
            MoveKind.COPY -> MR.strings.neiro_migration_copying
            MoveKind.MATCH -> MR.strings.neiro_match_matching
            MoveKind.DELETE -> MR.strings.neiro_explorer_deleting
        },
    )
    val numbers = remember { NumberFormat.getIntegerInstance() }
    val context = LocalContext.current
    val freed = progress.bytes.takeIf { it > 0 }?.let { " · ${Formatter.formatShortFileSize(context, it)}" }
    return MigrationMessage(
        "$label · ${numbers.format(progress.done)}/${numbers.format(progress.total)}${freed.orEmpty()}",
    )
}

@Composable
private fun Pill(message: MigrationMessage, navigator: Navigator, onDismiss: () -> Unit) {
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
                .padding(start = 20.dp, end = if (message.action != null) 4.dp else 20.dp, top = 6.dp, bottom = 6.dp),
        ) {
            val parts = message.text.split(" · ")
            Text(
                text = buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = FontWeight.Medium)) { append(parts.first()) }
                    parts.drop(1).forEach { part ->
                        withStyle(SpanStyle(color = colours.inverseOnSurface.copy(alpha = 0.75f))) {
                            append(" · ")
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
                    action.onClick(navigator)
                    onDismiss()
                },
                colors = ButtonDefaults.textButtonColors(contentColor = colours.inversePrimary),
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(text = action.label, style = MaterialTheme.typography.labelLarge)
            }
            IconButton(onClick = onDismiss) {
                Icon(
                    imageVector = MaterialSymbols.Rounded.Close,
                    contentDescription = stringResource(MR.strings.action_close),
                )
            }
        }
    }
}
