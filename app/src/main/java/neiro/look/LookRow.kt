package neiro.look

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import dev.icerock.moko.resources.StringResource
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState

/** The looks, as words; the mark is at [place] between them, or at the one picked. */
@Composable
internal fun LookRow(
    modifier: Modifier = Modifier,
    place: (() -> Float)? = null,
    onPick: (Look) -> Unit = rememberLookChange(),
) {
    val look by remember { LookPreferences.instance.look }.collectAsState()
    val label = stringResource(MR.strings.neiro_look)
    PlaceWords(
        words = Look.entries.map { entry -> PlaceWord(stringResource(entry.title)) { onPick(entry) } },
        selected = look.ordinal,
        place = place ?: { look.ordinal.toFloat() },
        modifier = modifier.semantics { contentDescription = label },
    )
}

internal val Look.title: StringResource
    get() = when (this) {
        Look.MATERIAL -> MR.strings.neiro_look_material
        Look.LINE -> MR.strings.neiro_look_line
        Look.CUT -> MR.strings.neiro_look_cut
    }
