package neiro.setup

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.kanade.tachiyomi.ui.main.MainActivity
import neiro.look.LookDraft
import neiro.look.LookRow
import neiro.look.ThemeChoices
import neiro.look.appLook
import neiro.look.rememberLookChange
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/**
 * The first screen, which stands as Home does: how the app is to look, and the way in, with a backup or without. When it
 * is set up again also what there is to choose about the library. [onStart] gets whether there is one.
 */
@Composable
internal fun SetupFirst(
    onStart: (withSeries: Boolean) -> Unit,
    /** Null until it's known. */
    isEmpty: Boolean? = remember { Setup.instance }.isEmpty.collectAsStateWithLifecycle().value,
    apps: List<LikeApp> = rememberLikeApps(),
) {
    val context = LocalContext.current
    if (isEmpty == null) return
    LaunchedEffect(Unit) { (context as? MainActivity)?.ready = true }
    val needs = currentNeeds().filter { it !is Need.Updating && it !is Need.LoggedOut && it !is Need.OldMusic }
    val isChecking by remember { Restore.instance.checking }.collectAsStateWithLifecycle()
    val pick = rememberRestorePicker()
    val notificationsFirst = rememberNotificationsFirst()
    val changeLook = rememberLookChange()
    val look = appLook
    SetupFrame(
        most = 0.52f,
        done = 1f,
        picture = Modifier.clickable(interactionSource = null, indication = null) { changeLook(null) },
        rest = {
            look.title(
                stringResource(MR.strings.app_name),
                Modifier.padding(start = look.margin, end = look.margin, top = 12.dp),
                onOneLine = false,
            )
            AnimatedVisibility(needs.isNotEmpty()) {
                Column(Modifier.padding(top = 4.dp)) { needs.forEach { NeedLine(it) } }
            }
            LookRow(Modifier.padding(top = 8.dp))
            ThemeChoices()
            if (!isEmpty) LibraryChoices()
        },
        foot = {
            StartButton(stringResource(MR.strings.neiro_setup_start)) {
                notificationsFirst {
                    LookDraft.store()
                    onStart(!isEmpty)
                }
            }
            SecondButton(
                label = stringResource(MR.strings.pref_restore_backup),
                enabled = !isChecking,
                leading = apps.mapNotNull { it.icon }.take(2).ifEmpty { null }?.let { icons ->
                    {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            icons.forEach { AppIcon(it, 28.dp) }
                        }
                    }
                },
            ) {
                notificationsFirst {
                    LookDraft.store()
                    pick()
                }
            }
        },
    )
}
