package neiro.setup

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import neiro.home.HomePreferences
import neiro.home.HomeTabs
import neiro.home.OpensOn
import neiro.look.ClockVeil
import neiro.look.MainButton
import neiro.look.PictureEdge
import neiro.look.PlaceWord
import neiro.look.PlaceWords
import neiro.look.appLook
import neiro.look.lookColors
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import kotlin.math.roundToInt

/**
 * A page of setup or of a restore: the drawn page, [done] of it inked and [most] of the height at the most, then [rest],
 * and [foot] at the screen's foot. On a wide window they stand beside it.
 */
@Composable
internal fun SetupFrame(
    most: Float,
    done: Float,
    modifier: Modifier = Modifier,
    picture: Modifier = Modifier,
    rest: @Composable ColumnScope.() -> Unit,
    foot: @Composable ColumnScope.() -> Unit,
) {
    val look = appLook
    Scaffold(modifier) { padding ->
        val scroll = rememberScrollState()
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val edge = if (maxWidth >= 600.dp && maxWidth > maxHeight) PictureEdge.END else PictureEdge.FOOT
            val height = maxHeight - padding.calculateBottomPadding()
            PictureAndRest(
                edge = edge,
                height = height,
                most = most,
                top = padding.calculateTopPadding(),
                modifier = Modifier
                    .verticalScroll(scroll)
                    .padding(PaddingValues(bottom = padding.calculateBottomPadding())),
                picture = {
                    SetupPage(
                        Modifier
                            .fillMaxSize()
                            .then(if (done < 1f) look.pictureOutline(edge) else Modifier)
                            .then(look.pictureEdge(edge, 0f, lookColors.accent))
                            // The words beside it say it to TalkBack
                            .clearAndSetSemantics {}
                            .then(picture),
                        done,
                    )
                },
            ) {
                // What the picture leaves, so the foot stands at the screen's
                val least = if (edge == PictureEdge.FOOT) (height * (1 - most) - 8.dp).coerceAtLeast(0.dp) else 0.dp
                Column(Modifier.heightIn(min = least)) {
                    rest()
                    Spacer(Modifier.weight(1f))
                    foot()
                }
            }
            ClockVeil(padding.calculateTopPadding(), lookColors.bg, { scroll.value.toFloat() }) { Float.MAX_VALUE }
        }
    }
}

/**
 * The [picture] at the top of the screen, whose status bar is [top] high, as high as [rest] under it leaves it of
 * [height], so both show without scrolling where the screen allows; [most] of the height at the most. On its side it
 * takes all of the [height], with [rest] beside its foot.
 */
@Composable
private fun PictureAndRest(
    edge: PictureEdge,
    height: Dp,
    top: Dp,
    most: Float,
    modifier: Modifier,
    picture: @Composable () -> Unit,
    rest: @Composable () -> Unit,
) {
    Layout(
        content = {
            Box { picture() }
            Column { rest() }
        },
        modifier = modifier,
    ) { (pictures, column), constraints ->
        val width = constraints.maxWidth
        val beside = edge == PictureEdge.END
        val wide = if (beside) (width * 0.52f).roundToInt() else width
        val text = column.measure(Constraints.fixedWidth(if (beside) width - wide else width))
        val high = if (beside) {
            maxOf(height.roundToPx(), top.roundToPx() + text.height)
        } else {
            // Clear of the bar
            ((height - 8.dp).roundToPx() - text.height)
                .coerceAtMost(min(height * most, top + width.toDp() * 1.4f).roundToPx())
                .coerceAtLeast((height * 0.26f).roundToPx())
        }
        val shown = pictures.measure(Constraints.fixed(wide, high))
        layout(width, if (beside) high else high + text.height) {
            shown.placeRelative(0, 0)
            text.placeRelative(width - text.width, if (beside) high - text.height else high)
        }
    }
}

/** The one button that leads on. */
@Composable
internal fun StartButton(label: String, enabled: Boolean = true, onClick: () -> Unit) = appLook.mainButton(
    MainButton(label, null, label, lookColors.accent, lookColors.onAccent, onClick, enabled),
    Modifier.padding(top = 16.dp, bottom = 8.dp),
)

/** Under the [StartButton], quieter and lower; [leading] stands before the words. */
@Composable
internal fun SecondButton(
    label: String,
    enabled: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) = appLook.secondButton(
    MainButton(label, null, label, appLook.secondGround, lookColors.ink, onClick, enabled, leading = leading),
    Modifier.padding(bottom = 8.dp),
)

/** What there is to choose once there is a library: where the app opens, and where Updates and History are. */
@Composable
internal fun LibraryChoices() {
    val preferences = remember { HomePreferences.instance }
    val opensOn by preferences.opensOn.collectAsState()
    val saved by preferences.tabs.collectAsState()
    val bar = remember(saved) { HomeTabs.parse(saved) }
    val places = OpensOn.entries.filter { HomeTabs.placeOf(it.route, bar) in bar }
    fun lists(inBar: Boolean) = preferences.tabs.set(HomeTabs.save(HomeTabs.withLists(bar, inBar)))
    Column {
        Choice(
            label = stringResource(MR.strings.neiro_opens_on),
            words = places.map { place -> PlaceWord(stringResource(place.title)) { preferences.opensOn.set(place) } },
            selected = places.indexOf(opensOn).coerceAtLeast(0),
        )
        Choice(
            label = stringResource(MR.strings.neiro_setup_lists),
            words = listOf(
                PlaceWord(stringResource(MR.strings.neiro_setup_lists_home)) { lists(inBar = false) },
                PlaceWord(stringResource(MR.strings.neiro_setup_lists_bar)) { lists(inBar = true) },
            ),
            selected = if (bar.containsAll(HomeTabs.lists)) 1 else 0,
        )
    }
}

@Composable
private fun Choice(label: String, words: List<PlaceWord>, selected: Int) {
    Column {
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
