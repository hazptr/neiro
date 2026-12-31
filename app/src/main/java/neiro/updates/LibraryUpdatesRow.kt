package neiro.updates

import android.text.format.DateUtils
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import eu.kanade.presentation.more.settings.Preference
import eu.kanade.presentation.more.settings.widget.TextPreferenceWidget
import mihon.core.navigation.LocalNavigator
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Refresh
import neiro.look.LookIcon
import neiro.look.lookIcon
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/** [next] in a few words. */
@Composable
internal fun nextUpdateText(next: NextUpdate): String = when (next) {
    NextUpdate.Off -> stringResource(MR.strings.neiro_updates_auto_off)

    NextUpdate.Running -> stringResource(MR.strings.neiro_updates_running)

    NextUpdate.Due -> stringResource(MR.strings.neiro_updates_due)

    is NextUpdate.At -> stringResource(
        MR.strings.neiro_updates_next,
        DateUtils.getRelativeTimeSpanString(next.at, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS),
    )

    is NextUpdate.Waiting -> stringResource(next.reason.label)
}

/** Library settings' row for the updates screen, with the next automatic update. */
@Composable
fun libraryUpdatesPreference(): Preference.PreferenceItem.TextPreference {
    val navigator = LocalNavigator.current
    val next by remember { updatesGraph().updateSchedule.next }.collectAsState(initial = null)
    return Preference.PreferenceItem.TextPreference(
        title = stringResource(MR.strings.neiro_updates_title),
        subtitle = next?.let { nextUpdateText(it) },
        onClick = { navigator.push(LibraryUpdatesRoute) },
    )
}

/** More's row for the same. */
@Composable
fun LibraryUpdatesRow() {
    val item = libraryUpdatesPreference()
    TextPreferenceWidget(
        title = item.title,
        subtitle = item.subtitle?.toString(),
        icon = lookIcon(LookIcon.UPDATES, MaterialSymbols.Rounded.Refresh),
        onPreferenceClick = item.onClick,
    )
}
