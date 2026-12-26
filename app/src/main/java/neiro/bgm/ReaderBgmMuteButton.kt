package neiro.bgm

import androidx.compose.material3.Icon
import androidx.compose.material3.IconToggleButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.tooling.preview.PreviewLightDark
import eu.kanade.presentation.theme.TachiyomiPreviewTheme
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.VolumeOff
import mihon.icons.materialsymbols.rounded.VolumeUp
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/** Mutes the music. The translucent pane behind it is the caller's, so the loading spinner can share it. */
@Composable
fun ReaderBgmMuteButton(muted: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val label = stringResource(if (muted) MR.strings.action_bgm_unmute else MR.strings.action_bgm_mute)
    val state = stringResource(if (muted) MR.strings.on else MR.strings.off)
    // The label sits on the toggle itself, not the icon, so one node carries the label and the state.
    IconToggleButton(
        checked = muted,
        onCheckedChange = { onToggle() },
        modifier = modifier.semantics {
            contentDescription = label
            stateDescription = state
        },
    ) {
        Icon(
            imageVector = if (muted) MaterialSymbols.Rounded.VolumeOff else MaterialSymbols.Rounded.VolumeUp,
            contentDescription = null,
            tint = ReaderBgmColors.Active,
        )
    }
}

@PreviewLightDark
@Composable
private fun ReaderBgmMuteButtonPreview() {
    TachiyomiPreviewTheme {
        ReaderBgmMuteButton(muted = false, onToggle = {}, modifier = Modifier.readerBgmPane { 1f })
    }
}
