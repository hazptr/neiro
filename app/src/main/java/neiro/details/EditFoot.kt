package neiro.details

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.components.DropdownMenu
import eu.kanade.tachiyomi.data.track.Tracker
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.KeyboardArrowDown
import neiro.details.DetailsLoad.Outcome
import neiro.look.WorkingRing
import neiro.look.appLook
import neiro.look.lookColors
import neiro.network.OnReturn
import neiro.story.Quiet
import neiro.story.Word
import neiro.track.MANGABAKA
import neiro.track.TrackerLogo
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/** Under the editor and More: details from the trackers, and all of the source's back. */
@Composable
internal fun EditFoot(form: EditForm) = Row(
    Modifier.fillMaxWidth().padding(horizontal = appLook.margin - WORD_EDGE),
    verticalAlignment = Alignment.CenterVertically,
) {
    val actions = form.actions
    FlowRow(Modifier.weight(1f), itemVerticalAlignment = Alignment.CenterVertically) {
        when (form.draft.load?.outcome) {
            null -> if (form.draft.asks.isEmpty()) {
                Accent(stringResource(MR.strings.neiro_edit_load_from, MANGABAKA)) { form.open(EditPage.SEARCH) }
            } else {
                Accent(stringResource(MR.strings.neiro_edit_load), actions::load)
            }

            Outcome.LOADING -> Loading(form)

            Outcome.LOADED -> TakeAll(form)

            Outcome.OFFLINE -> {
                Said(stringResource(MR.strings.exception_offline))
                Accent(stringResource(MR.strings.action_retry), actions::retry)
                OnReturn(actions::retry)
            }

            Outcome.FAILED -> {
                Said(stringResource(MR.strings.neiro_live_failed))
                Accent(stringResource(MR.strings.action_retry), actions::retry)
            }

            Outcome.NOT_FOUND -> {
                Said(stringResource(MR.strings.neiro_edit_not_found))
                Accent(stringResource(MR.strings.neiro_tracking_search_on, MANGABAKA)) { form.open(EditPage.SEARCH) }
            }
        }
    }
    if (form.session.isEdited) Word(stringResource(MR.strings.neiro_edit_reset_all), actions::reset)
}

@Composable
private fun Accent(text: String, onClick: () -> Unit) = Word(text, onClick, color = lookColors.accent)

/** What came of loading, where the words to tap are. */
@Composable
private fun Said(text: String) = Text(
    text = text,
    modifier = Modifier.padding(horizontal = WORD_EDGE).semantics { liveRegion = LiveRegionMode.Polite },
    color = lookColors.mid,
    style = MaterialTheme.typography.labelLarge,
)

/** Who is asked, each lit once it has answered. */
@Composable
private fun Loading(form: EditForm) {
    val words = stringResource(MR.strings.neiro_edit_loading)
    Box(
        Modifier
            .heightIn(min = 48.dp)
            .padding(horizontal = WORD_EDGE)
            .clearAndSetSemantics {
                contentDescription = words
                liveRegion = LiveRegionMode.Polite
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            WorkingRing(Modifier.size(18.dp), strokeWidth = 2.dp)
            Text(words, color = lookColors.mid, style = MaterialTheme.typography.labelLarge)
            form.draft.load?.replies.orEmpty().forEach { (who, reply) ->
                form.actions.tracker(who)?.let { Logo(it, Modifier.alpha(if (reply == Reply.Waiting) 0.3f else 1f)) }
            }
        }
    }
}

@Composable
internal fun Logo(tracker: Tracker, modifier: Modifier = Modifier) =
    TrackerLogo(tracker, 24.dp, modifier.clearAndSetSemantics {})

/** Whose details to take all of. Those that didn't load are asked again there. */
@Composable
private fun TakeAll(form: EditForm) {
    val draft = form.draft
    val replies = draft.load?.replies.orEmpty()
    val more = remember(draft) { draft.load?.told.orEmpty().filter(draft::hasMore).mapTo(HashSet()) { it.who } }
    if (more.isEmpty() && replies.values.none { it is Reply.Failed }) return
    var isOpen by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier
                .clip(MaterialTheme.shapes.extraLarge)
                .clickable(role = Role.Button) { isOpen = true }
                .heightIn(min = 48.dp)
                .padding(horizontal = WORD_EDGE),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(MR.strings.neiro_edit_take_all),
                color = lookColors.accent,
                style = MaterialTheme.typography.labelLarge,
            )
            Icon(MaterialSymbols.Rounded.KeyboardArrowDown, contentDescription = null, tint = lookColors.accent)
        }
        DropdownMenu(isOpen, onDismissRequest = { isOpen = false }, offset = DpOffset(0.dp, 0.dp)) {
            replies.forEach { (who, reply) ->
                val tracker = form.actions.tracker(who) ?: return@forEach
                Whose(tracker, reply, hasMore = who in more) {
                    if (reply is Reply.Failed) {
                        form.actions.retry(who)
                    } else {
                        isOpen = false
                        form.actions.takeAll(who)
                    }
                }
            }
        }
    }
}

@Composable
internal fun Whose(tracker: Tracker, reply: Reply, hasMore: Boolean, onClick: () -> Unit) = DropdownMenuItem(
    text = { Text(tracker.name, style = MaterialTheme.typography.bodyLarge) },
    leadingIcon = { Logo(tracker) },
    trailingIcon = {
        when (reply) {
            Reply.Waiting -> WorkingRing(Modifier.size(18.dp), strokeWidth = 2.dp)
            Reply.NotFound -> Quiet(stringResource(MR.strings.neiro_edit_not_found))
            is Reply.Failed -> Quiet(stringResource(MR.strings.neiro_live_failed))
            is Reply.Told -> Unit
        }
    },
    onClick = onClick,
    enabled = hasMore || reply is Reply.Failed,
)
