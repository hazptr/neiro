package neiro.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Public
import mihon.icons.simpleicons.Discord
import mihon.icons.simpleicons.Github
import mihon.icons.simpleicons.SimpleIcons
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.LinkIcon
import tachiyomi.presentation.core.i18n.stringResource

const val NEIRO_DISCORD = "https://discord.gg/rxsk7k2S3s"

/** The About screen's row of links, where Mihon has its own. */
@Composable
fun AboutLinks() {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.Center,
    ) {
        LinkIcon(
            label = stringResource(MR.strings.website),
            icon = MaterialSymbols.Rounded.Public,
            url = "https://hazptr.github.io/neiro/",
        )
        LinkIcon(label = "Discord", icon = SimpleIcons.Discord, url = NEIRO_DISCORD)
        LinkIcon(label = "GitHub", icon = SimpleIcons.Github, url = "https://github.com/hazptr/neiro")
    }
}
