package neiro.look.cut

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.util.formatChapterNumber
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.KeyboardArrowRight
import mihon.icons.materialsymbols.rounded.Favorite
import neiro.home.rememberCoverColors
import neiro.look.LookIcon
import neiro.look.LookLiveBar
import neiro.look.lookColors
import neiro.look.lookIcon
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/** The main button with the chapter's number, then the library and the next series in straight panels. */
@Composable
internal fun CutLiveBar(bar: LookLiveBar) {
    val colors = lookColors
    val cover = rememberCoverColors(bar.cover)
    val canRead = bar.onRead != null
    val container by animateColorAsState(if (canRead) cover.container else colors.panel, cutSpec(), label = "read")
    val content by animateColorAsState(if (canRead) cover.content else colors.mid, cutSpec(), label = "readText")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.bg)
            .navigationBarsPadding()
            .padding(top = 8.dp, bottom = 8.dp, end = PageMargin),
        horizontalArrangement = Arrangement.spacedBy(Gutter),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CutMainButton(
            label = stringResource(if (bar.continuing) MR.strings.neiro_home_continue else MR.strings.action_start),
            number = bar.chapterNumber.takeIf { canRead && it >= 0 }?.let { formatChapterNumber(it) },
            container = container,
            content = content,
            onClick = { bar.onRead?.invoke() },
            modifier = Modifier.weight(1f),
            enabled = canRead,
        )
        IconPanel(
            icon = lookIcon(LookIcon.FAVOURITE, MaterialSymbols.Rounded.Favorite, selected = bar.favorite),
            name = stringResource(if (bar.favorite) MR.strings.in_library else MR.strings.add_to_library),
            color = if (bar.favorite) colors.accent else colors.ink,
            onClick = bar.onLibrary,
        )
        IconPanel(
            icon = MaterialSymbols.AutoMirroredRounded.KeyboardArrowRight,
            name = stringResource(MR.strings.neiro_live_next),
            color = if (bar.onNext != null) colors.ink else colors.mid,
            onClick = bar.onNext,
        )
    }
}

@Composable
private fun IconPanel(icon: ImageVector, name: String, color: Color, onClick: (() -> Unit)?) {
    Box(
        modifier = Modifier
            .size(48.dp, 56.dp)
            .clip(CoverCorners)
            .background(lookColors.tone)
            .clickable(enabled = onClick != null, role = Role.Button) { onClick?.invoke() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = name, tint = color)
    }
}
