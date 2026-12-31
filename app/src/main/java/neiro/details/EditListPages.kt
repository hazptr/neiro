package neiro.details

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.icerock.moko.resources.StringResource
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Add
import mihon.icons.materialsymbols.rounded.Close
import neiro.look.appLook
import neiro.look.lookColors
import neiro.look.lookLabelledGap
import neiro.story.Quiet
import neiro.story.Word
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/** The tags as words, which a tap takes out or brings back. While one is typed, what it may become. [library]: its tags. */
@Composable
internal fun EditTagsPage(form: EditForm, library: List<String>, onWriting: (Boolean) -> Unit) = Column {
    val tags = ManyField.Tags
    val settled = form.session.settled ?: return@Column
    val known = remember(settled.given, library) { settled.given.genre.orEmpty() + library }
    val focus = LocalFocusManager.current
    var text by remember(form.session.id, form.session.revision) { mutableStateOf("") }

    TopField(
        text = text,
        placeholder = stringResource(MR.strings.action_add),
        onText = { words ->
            text = words
            form.typed(tags) { tags.add(it, tagsIn(words, known)) }
        },
        keyAction = if (text.isBlank()) form.keyAction else ImeAction.Done,
        onKey = { if (text.isBlank()) form.goOn() else form.actions.left() },
        onFocus = { isFocused ->
            onWriting(isFocused)
            if (!isFocused) form.actions.left()
        },
    )
    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 12.dp)) {
        if (text.isNotBlank()) {
            tagsLike(text.substringAfterLast(','), known, tags.shown(settled)).forEach { tag ->
                Suggestion(tag) {
                    // Those typed before a comma stay
                    val before = tagsIn(text.substringBeforeLast(',', ""), known)
                    form.actions.picked { tags.add(it, before + tag) }
                }
            }
        } else {
            Counted(form, tags, settled)
            FlowRow(
                Modifier.padding(horizontal = appLook.margin - WORD_EDGE / 2),
            ) {
                tags.lines(settled).forEach { line ->
                    Box(
                        Modifier
                            .toggleable(line.isOn, role = Role.Checkbox) {
                                focus.clearFocus()
                                form.actions.done { tags.toggle(it, line) }
                            }
                            .heightIn(min = 48.dp)
                            .padding(horizontal = WORD_EDGE / 2),
                        contentAlignment = Alignment.Center,
                    ) {
                        appLook.editedWord(AnnotatedString(line.value), line.isOn, line.own != null)
                    }
                }
            }
            OfferedLines(form, tags, settled) { those, onAdd ->
                OfferedWords(those) {
                    focus.clearFocus()
                    onAdd(it)
                }
            }
        }
    }
}

@Composable
private fun Suggestion(tag: String, onClick: () -> Unit) = Row(
    Modifier
        .fillMaxWidth()
        .clickable(role = Role.Button, onClick = onClick)
        .heightIn(min = 48.dp)
        .padding(horizontal = appLook.margin, vertical = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Text(
        "+",
        Modifier.width(22.dp).clearAndSetSemantics {},
        color = lookColors.accent,
        style = MaterialTheme.typography.titleMedium,
        textAlign = TextAlign.Center,
    )
    Text(tag, color = lookColors.ink, style = appLook.fitted(MaterialTheme.typography.bodyLarge, tag))
}

/** How many of a list's lines count, and all of them out or as the source has them. */
@Composable
private fun <T> Counted(form: EditForm, field: ManyField<T>, series: EditedSeries) = Row(
    Modifier.fillMaxWidth().padding(start = appLook.margin, end = appLook.margin - WORD_EDGE).heightIn(min = 48.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    val lines = field.lines(series)
    val on = lines.count { it.isOn }
    Quiet(stringResource(MR.strings.neiro_uploads_coverage, on, lines.size), Modifier.weight(1f))
    if (on > 0) {
        Word(stringResource(MR.strings.neiro_story_clear), { form.actions.done(field::clear) })
    }
    if (field.isEdited(series.edits)) {
        Word(stringResource(MR.strings.action_reset), { form.actions.done(field::reset) })
    }
}

/** A line of a list being written: [line], or a new one. */
private class Writing<T>(
    val line: T?,
    val parts: List<String>,
    /** The part typed in, or the wrong one. */
    val at: Int,
    val isWrong: Boolean = false,
    val isTyped: Boolean = false,
) {
    fun with(part: Int, text: String) =
        Writing(line, parts.mapIndexed { i, it -> if (i == part) text else it }, part, isTyped = true)
}

/** A list of lines written in parts called [names]: a tap on one's words changes them, its mark takes it out or back. */
@Composable
internal fun <T> EditLinesPage(
    form: EditForm,
    field: ManyField<T>,
    names: List<StringResource>,
    onWriting: (Boolean) -> Unit,
) = Column {
    val settled = form.session.settled ?: return@Column
    val focus = LocalFocusManager.current
    var writing by remember(form.session.id) { mutableStateOf<Writing<T>?>(null) }
    // Goes up with each line begun, for its fields to be new ones
    var begun by remember { mutableIntStateOf(0) }
    // Goes up each time the part it is at is to have the keyboard
    var turn by remember { mutableIntStateOf(0) }
    LaunchedEffect(form.session.isTyping) {
        // Undo took what is written
        if (!form.session.isTyping && writing?.isTyped == true) {
            writing = null
            focus.clearFocus()
        }
    }

    fun begin(line: T?) {
        val parts = line?.let(field.parts) ?: names.map { "" }
        writing = Writing(line, parts, if (line == null) 0 else parts.lastIndex)
        begun++
        turn++
    }

    /** Whether what is written is a line, or nothing; else it stays, marked. */
    fun finish(): Boolean {
        val now = writing ?: return true
        val wrong = field.bad(now.parts)
        if (wrong != null) {
            writing = Writing(now.line, now.parts, wrong, isWrong = true, isTyped = now.isTyped)
            return false
        }
        writing = null
        form.actions.left()
        return true
    }

    @Composable
    fun Fields(drawn: Writing<T>, line: Int) = LineFields(
        names = names,
        writing = drawn,
        key = line,
        turn = turn,
        onText = { part, text ->
            // Not that of a line another has been begun after
            writing?.takeIf { line == begun }?.with(part, text)?.let { next ->
                writing = next
                form.typed(field) { field.write(it, next.line, next.parts) }
            }
        },
        // Before what was typed last is drawn, too
        onNext = { part ->
            val now = writing ?: drawn
            if (part < names.lastIndex) {
                writing = Writing(now.line, now.parts, part + 1, isTyped = now.isTyped)
                turn++
            } else {
                val isAdding = now.line == null && now.parts.none(String::isBlank)
                when {
                    !finish() -> turn++
                    isAdding -> begin(null)
                    else -> focus.clearFocus()
                }
            }
        },
        onFocus = { isFocused ->
            onWriting(isFocused)
            // Not one that has been begun since
            if (!isFocused && line == begun) {
                val _ = finish()
            }
        },
    )

    val adding = writing?.takeIf { it.line == null }
    if (adding != null) Fields(adding, begun) else AddLine { if (finish()) begin(null) }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 12.dp)) {
        Counted(form, field, settled)
        field.lines(settled).forEach { line ->
            val changed = writing?.takeIf { it.line == line.value && line.isOn }
            if (changed != null) {
                Fields(changed, begun)
            } else {
                Line(
                    parts = field.parts(line.value),
                    line = line,
                    onWrite = { if (finish()) begin(line.value) },
                    onToggle = { if (finish()) form.actions.done { field.toggle(it, line) } },
                )
            }
        }
        OfferedLines(form, field, settled) { those, onAdd ->
            those.forEach { line ->
                val add = { if (finish()) onAdd(line) }
                Line(
                    field.parts(line),
                    ListLine(line, isOn = true, own = null),
                    onWrite = add,
                    onToggle = add,
                    isOffered = true,
                )
            }
        }
    }
}

/** Looks like a field until a tap makes it the parts of a new line. */
@Composable
private fun AddLine(onClick: () -> Unit) = TopField(
    text = "",
    placeholder = stringResource(MR.strings.action_add),
    onText = {},
    keyAction = ImeAction.Next,
    onKey = {},
    onFocus = { if (it) onClick() },
)

@Composable
private fun <T> LineFields(
    names: List<StringResource>,
    writing: Writing<T>,
    key: Int,
    turn: Int,
    onText: (Int, String) -> Unit,
    onNext: (Int) -> Unit,
    onFocus: (Boolean) -> Unit,
) {
    val focuses = remember { names.map { FocusRequester() } }
    var live by remember { mutableIntStateOf(-1) }
    var hasFocus by remember { mutableStateOf(false) }
    LaunchedEffect(turn) { focuses[writing.at].requestFocus() }
    Column(
        Modifier
            .onFocusChanged {
                if (it.hasFocus == hasFocus) return@onFocusChanged
                hasFocus = it.hasFocus
                onFocus(it.hasFocus)
            }
            .padding(horizontal = appLook.margin)
            .padding(top = 8.dp, bottom = lookLabelledGap()),
        verticalArrangement = Arrangement.spacedBy(lookLabelledGap()),
    ) {
        names.forEachIndexed { part, name ->
            TypeField(
                name = stringResource(name),
                text = writing.parts[part],
                key = key,
                onText = { onText(part, it) },
                onFocus = { isFocused ->
                    if (isFocused) {
                        live = part
                    } else if (live == part) {
                        live = -1
                    }
                },
                isLive = live == part,
                keyboard = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Words,
                    keyboardType = if (name == MR.strings.neiro_copy_link) KeyboardType.Uri else KeyboardType.Text,
                    imeAction = if (part < names.lastIndex) ImeAction.Next else ImeAction.Done,
                ),
                onKey = { onNext(part) },
                modifier = Modifier.focusRequester(focuses[part]),
                isWrong = writing.isWrong && writing.at == part,
            )
        }
    }
}

@Composable
private fun <T> Line(
    parts: List<String>,
    line: ListLine<T>,
    onWrite: () -> Unit,
    onToggle: () -> Unit,
    isOffered: Boolean = false,
) = Row(
    Modifier.padding(start = appLook.margin, end = appLook.margin - WORD_EDGE),
    verticalAlignment = Alignment.CenterVertically,
) {
    val struck = if (line.isOn) null else TextDecoration.LineThrough
    val isIn = line.isOn && !isOffered
    Column(
        Modifier
            .weight(1f)
            .clickable(
                enabled = line.isOn,
                onClickLabel = stringResource(if (isOffered) MR.strings.action_add else MR.strings.action_edit),
                role = Role.Button,
                onClick = onWrite,
            )
            .heightIn(min = 52.dp)
            .padding(vertical = 6.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = parts.first(),
            color = when {
                !line.isOn -> lookColors.mid
                line.own != null -> lookColors.accent
                else -> lookColors.ink
            },
            style = appLook.fitted(MaterialTheme.typography.bodyLarge, parts.first()),
            textDecoration = struck,
        )
        parts.getOrNull(1)?.let {
            Text(
                text = it.removePrefix("https://"),
                color = lookColors.mid,
                style = appLook.fitted(MaterialTheme.typography.bodyMedium, it),
                textDecoration = struck,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    val name = stringResource(if (isIn) MR.strings.action_remove else MR.strings.action_add)
    IconButton(onClick = onToggle, Modifier.semantics { contentDescription = "$name, ${parts.first()}" }) {
        Icon(
            if (isIn) MaterialSymbols.Rounded.Close else MaterialSymbols.Rounded.Add,
            contentDescription = null,
            tint = if (isIn) lookColors.mid else lookColors.accent,
        )
    }
}
