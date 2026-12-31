package neiro.details

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import neiro.chapters.ChoiceRow
import neiro.look.appLook
import neiro.look.dotted
import neiro.look.lookColors
import neiro.story.Word
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/** Who has a value: "Source · AniList". */
@Composable
internal fun EditForm.namesOf(voice: Voice<*>): String {
    val source = stringResource(MR.strings.neiro_chapters_source)
    return voice.who.map { if (it == null) source else actions.nameOf(it).orEmpty() }.dotted()
}

/** What the field being typed in could be: a tap takes it. */
@Composable
internal fun Offers(form: EditForm, field: TypedField) {
    if (field != form.live) return
    val series = form.series
    val voices = remember(form.draft, field) { field.field.voices(form.draft) }
    val others = remember(series, voices) {
        if (field ==
            TypedField.TITLE
        ) {
            ManyField.Titles.shown(series) - voices.mapTo(HashSet()) { it.value }
        } else {
            emptyList()
        }
    }
    Column(Modifier.padding(top = 3.dp)) {
        voices.forEach { voice -> Offer(form, field, voice.value, form.namesOf(voice), voice.who.first()) }
        others.distinct().forEach { Offer(form, field, it, who = null, from = null) }
    }
}

/** A [value] to take, and [who] has it; [from] is kept with it. */
@Composable
private fun Offer(form: EditForm, field: TypedField, value: String, who: String?, from: Origin?) = ChoiceRow(
    selected = value == field.shown(form.series),
    title = field.figure(value),
    onClick = {
        form.actions.picked { field.set(it, value, from) }
        form.goOn()
    },
    modifier = Modifier.padding(horizontal = appLook.margin, vertical = 6.dp),
    subtitle = who,
    maxLines = 3,
)

/** What the trackers have that a list lacks, under who has it, each line drawn by [lines]. */
@Composable
internal fun <T> OfferedLines(
    form: EditForm,
    field: ManyField<T>,
    series: EditedSeries,
    lines: @Composable (List<T>, onAdd: (T) -> Unit) -> Unit,
) {
    val offered = remember(form.draft.load, field, series) { field.offered(form.draft, series) }
    offered.forEach { (told, missing) ->
        fun add(those: List<T>) = form.actions.done { field.add(it, those, told.origin) }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = appLook.margin, top = 12.dp, end = appLook.margin - WORD_EDGE)
                .heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            form.actions.tracker(told.who)?.let { Logo(it, Modifier.padding(end = 8.dp)) }
            Text(
                text = form.actions.nameOf(told.origin).orEmpty(),
                modifier = Modifier.weight(1f),
                color = lookColors.ink,
                style = MaterialTheme.typography.labelLarge,
            )
            Word(stringResource(MR.strings.neiro_edit_add_all), { add(missing) }, color = lookColors.accent)
        }
        lines(missing) { add(listOf(it)) }
    }
}

/** Tags to add, each with a tap. */
@Composable
internal fun OfferedWords(words: List<String>, onAdd: (String) -> Unit) = FlowRow(
    Modifier.padding(horizontal = appLook.margin - WORD_EDGE / 2),
) {
    val add = stringResource(MR.strings.action_add)
    words.forEach { word ->
        Box(
            Modifier
                .clickable(onClickLabel = add, role = Role.Button) { onAdd(word) }
                .heightIn(min = 48.dp)
                .padding(horizontal = WORD_EDGE / 2),
            contentAlignment = Alignment.Center,
        ) {
            appLook.editedWord(
                buildAnnotatedString {
                    withStyle(SpanStyle(lookColors.accent)) { append("+ ") }
                    append(word)
                },
                isOn = true,
                isOwn = false,
            )
        }
    }
}
