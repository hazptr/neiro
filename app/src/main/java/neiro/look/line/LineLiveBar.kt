package neiro.look.line

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.util.formatChapterNumber
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.KeyboardArrowRight
import mihon.icons.materialsymbols.rounded.Favorite
import neiro.home.movingCoverColors
import neiro.look.LookIcon
import neiro.look.LookLiveBar
import neiro.look.lookColors
import neiro.look.lookIcon
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/** The main button on its line, which ends at the library and the next series. */
@Composable
internal fun LineLiveBar(bar: LookLiveBar) {
    val colors = lookColors
    val cover = movingCoverColors(bar.cover)
    val canRead = bar.onRead != null
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.bg)
            .navigationBarsPadding()
            .padding(top = 8.dp, bottom = 8.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LineButton(
            text = when {
                !bar.continuing -> stringResource(MR.strings.neiro_live_start)
                bar.chapterNumber >= 0 ->
                    stringResource(MR.strings.neiro_home_continue_numbered, formatChapterNumber(bar.chapterNumber))
                else -> stringResource(MR.strings.neiro_home_continue)
            },
            color = if (canRead) cover.container else lerp(colors.bg, colors.ink, 0.1f),
            onColor = if (canRead) cover.content else colors.mid,
            onClick = { bar.onRead?.invoke() },
            modifier = Modifier.weight(1f),
            side = 34.dp,
            enabled = canRead,
        )
        IconButton(onClick = bar.onLibrary) {
            Icon(
                imageVector = lookIcon(LookIcon.FAVOURITE, MaterialSymbols.Rounded.Favorite, selected = bar.favorite),
                contentDescription = stringResource(
                    if (bar.favorite) MR.strings.in_library else MR.strings.add_to_library,
                ),
                tint = if (bar.favorite) colors.accent else colors.ink,
            )
        }
        IconButton(onClick = { bar.onNext?.invoke() }, enabled = bar.onNext != null) {
            Icon(
                MaterialSymbols.AutoMirroredRounded.KeyboardArrowRight,
                contentDescription = stringResource(MR.strings.neiro_live_next),
            )
        }
    }
}
