package neiro.setup

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import neiro.home.OpensOn
import neiro.look.LookRow
import neiro.look.PlaceWord
import neiro.look.PlaceWords
import neiro.look.appLook
import neiro.look.lookColors
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.TextButton
import tachiyomi.presentation.core.i18n.stringResource

/**
 * Setup, at the app's foot while the app is in use over it: the look, and which of the [places] it opens on, and where
 * Updates and History are.
 */
@Composable
internal fun SetupPanel(
    places: List<OpensOn>,
    opensOn: OpensOn,
    onOpensOn: (OpensOn) -> Unit,
    listsInBar: Boolean,
    onListsInBar: (Boolean) -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val title = stringResource(MR.strings.neiro_setup)
    val need = currentNeeds().firstOrNull { it !is Need.LoggedOut }
    Column(
        modifier
            .semantics { paneTitle = title }
            .background(lookColors.bg)
            // What is behind it isn't touched through it
            .pointerInput(Unit) {}
            .windowInsetsPadding(
                WindowInsets.navigationBars.union(WindowInsets.displayCutout)
                    .only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
            ),
    ) {
        HorizontalDivider(color = lookColors.rule)
        if (need != null) NeedLine(need)
        Row(verticalAlignment = Alignment.CenterVertically) {
            LookRow(Modifier.weight(1f))
            TextButton(onClick = onDone, modifier = Modifier.padding(end = appLook.margin - 12.dp)) {
                Text(stringResource(MR.strings.neiro_setup_done), style = MaterialTheme.typography.titleMedium)
            }
        }
        val opens = @Composable { rowModifier: Modifier ->
            Choice(
                label = stringResource(MR.strings.neiro_opens_on),
                words = places.map { place -> PlaceWord(stringResource(place.title)) { onOpensOn(place) } },
                selected = places.indexOf(opensOn).coerceAtLeast(0),
                modifier = rowModifier,
            )
        }
        val lists = @Composable { rowModifier: Modifier ->
            Choice(
                label = stringResource(MR.strings.neiro_setup_lists),
                words = listOf(
                    PlaceWord(stringResource(MR.strings.neiro_setup_lists_home)) { onListsInBar(false) },
                    PlaceWord(stringResource(MR.strings.neiro_setup_lists_bar)) { onListsInBar(true) },
                ),
                selected = if (listsInBar) 1 else 0,
                modifier = rowModifier,
            )
        }
        BoxWithConstraints {
            if (maxWidth >= 600.dp) {
                Row {
                    opens(Modifier.weight(3f))
                    lists(Modifier.weight(2f))
                }
            } else {
                Column {
                    opens(Modifier)
                    lists(Modifier)
                }
            }
        }
    }
}

@Composable
private fun Choice(label: String, words: List<PlaceWord>, selected: Int, modifier: Modifier) {
    Column(modifier) {
        Text(
            text = label,
            modifier = Modifier.padding(start = appLook.margin, top = 8.dp),
            color = lookColors.mid,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
        )
        PlaceWords(
            words = words,
            selected = selected,
            place = { selected.toFloat() },
            modifier = Modifier.semantics { contentDescription = label },
        )
    }
}
