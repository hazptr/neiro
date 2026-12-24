package neiro.setup

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.kanade.tachiyomi.ui.main.MainActivity
import neiro.home.PictureAndRest
import neiro.look.LookRow
import neiro.look.MainButton
import neiro.look.PictureEdge
import neiro.look.appLook
import neiro.look.lookColors
import neiro.look.rememberLookChange
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.components.material.TextButton
import tachiyomi.presentation.core.i18n.stringResource

/** The first screen: a page in the look, and the way in. It stands as Home does, which comes in its place. */
@Composable
internal fun SetupFirst(onStart: () -> Unit) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { (context as? MainActivity)?.ready = true }
    val restore = remember { Restore.instance }
    val running by restore.running.collectAsStateWithLifecycle(false)
    val stopped by remember { restore.stopped.changes() }.collectAsStateWithLifecycle(false)
    val share by restore.share.collectAsStateWithLifecycle()
    val problem by restore.problem.collectAsStateWithLifecycle()
    val pick = rememberRestorePicker()
    val changeLook = rememberLookChange()
    val look = appLook
    Scaffold { padding ->
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val edge = if (maxWidth >= 600.dp && maxWidth > maxHeight) PictureEdge.END else PictureEdge.FOOT
            PictureAndRest(
                edge = edge,
                height = maxHeight - padding.calculateBottomPadding(),
                under = 0.dp,
                top = padding.calculateTopPadding(),
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(PaddingValues(bottom = padding.calculateBottomPadding())),
                fills = true,
                picture = {
                    SetupPage(
                        Modifier
                            .fillMaxSize()
                            .then(look.pictureEdge(edge, if (running) share else 0f, lookColors.accent))
                            // The words under it say it to TalkBack
                            .clearAndSetSemantics {}
                            .clickable(interactionSource = null, indication = null) { changeLook(null) },
                    )
                },
            ) {
                look.title(
                    stringResource(MR.strings.app_name),
                    Modifier.padding(start = look.margin, end = look.margin, top = 12.dp),
                )
                RestoreText(
                    need = when {
                        running -> Need.Restoring(share)
                        problem != null -> problem?.let(Need::BadFile)
                        stopped -> Need.Stopped
                        else -> null
                    },
                    modifier = Modifier.padding(horizontal = look.margin, vertical = 2.dp),
                )
                look.mainButton(
                    MainButton(
                        label = stringResource(MR.strings.neiro_setup_start),
                        number = null,
                        together = stringResource(MR.strings.neiro_setup_start),
                        container = lookColors.accent,
                        content = lookColors.onAccent,
                        onClick = onStart,
                    ),
                    Modifier.padding(top = 10.dp),
                )
                LookRow(Modifier.padding(top = 8.dp))
                TextButton(
                    onClick = { if (running) restore.cancel() else pick() },
                    modifier = Modifier.padding(start = look.margin - 12.dp).heightIn(min = 48.dp),
                ) {
                    Text(
                        stringResource(if (running) MR.strings.action_cancel else MR.strings.pref_restore_backup),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
            }
        }
    }
}

/** What the restore has to say; its line is there without it too. */
@Composable
private fun RestoreText(need: Need?, modifier: Modifier) {
    var details by remember { mutableStateOf<FileProblem?>(null) }
    val restoring = stringResource(MR.strings.restoring_backup)
    val problem = (need as? Need.BadFile)?.problem?.takeIf { it.reason.isNotEmpty() }
    Text(
        text = need?.let { needText(it) }.orEmpty(),
        modifier = modifier
            .then(if (problem == null) Modifier else Modifier.clickable { details = problem })
            .semantics {
                liveRegion = LiveRegionMode.Polite
                // Not at every percent
                if (need is Need.Restoring) contentDescription = restoring
            },
        color = lookColors.mid,
        style = MaterialTheme.typography.bodyMedium,
        maxLines = 1,
    )
    details?.let { FileProblemDialog(it, onDismissRequest = { details = null }) }
}
