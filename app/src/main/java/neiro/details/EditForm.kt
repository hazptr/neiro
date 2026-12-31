package neiro.details

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.data.track.Tracker
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Close
import neiro.look.appLook
import neiro.look.lookColors
import neiro.look.lookField
import neiro.look.lookLabelled
import neiro.look.lookLabelledGap
import neiro.ui.fadingEnds
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/** What the editor's pages do with the series shown. */
interface EditActions {
    /**
     * For each letter: [change] is laid over what the [field] had when the visit to it began. [drawn]: the session's
     * revision that field was drawn with.
     */
    fun typed(field: Any, drawn: Int, change: (EditedSeries) -> SeriesEdits)

    /** One value taken in the place of what was being typed. */
    fun picked(change: (EditedSeries) -> SeriesEdits)
    fun done(change: (EditedSeries) -> SeriesEdits)
    fun left()
    fun undo()
    fun reset()
    fun setCover(from: PictureFrom)
    fun resetCover()
    fun setBanner(from: PictureFrom)
    fun choose(kind: PictureKind, choice: PictureChoice)

    /** Asks the trackers about the series, and from then on about each that comes next. */
    fun load()

    /** What MangaBaka says of its [entry], which the user picked. */
    fun load(entry: Long)
    fun retry()
    fun retry(who: Long)

    /** Has a look at the pictures there are of a [kind]. */
    fun look(kind: PictureKind)
    fun search(words: String)
    fun takeAll(who: Long)

    /** The next series, where there is one. */
    fun next()
    fun close()

    /** Who [origin] is, null for the user. */
    fun nameOf(origin: Origin?): String?
    fun tracker(id: Long): Tracker?
}

/** A page of the editor as it is now. */
@Stable
internal class EditForm(
    val session: EditSession,
    val draft: SeriesDraft,
    val actions: EditActions,
    /** The field typed in. */
    val live: TypedField?,
    val onFocus: (TypedField, Boolean) -> Unit,
    private val onPage: (EditPage) -> Unit,
    private val focus: FocusManager,
) {
    val series: EditedSeries get() = draft.series
    private val goesOn: Boolean get() = session.isRun && !session.isLast

    fun typed(field: Any, change: (EditedSeries) -> SeriesEdits) = actions.typed(field, session.revision, change)

    fun open(page: EditPage) {
        focus.clearFocus()
        onPage(page)
    }

    /** The keyboard's own key. */
    val keyAction: ImeAction get() = if (goesOn) ImeAction.Next else ImeAction.Done

    /** To the same place of the next series, or [orElse]. */
    fun goOn(orElse: () -> Unit = focus::clearFocus) = if (goesOn) actions.next() else orElse()
}

/** A page with [fields] under each other. What there is no room for fades, but not under the caret. */
@Composable
internal fun FieldsPage(form: EditForm, fields: @Composable ColumnScope.() -> Unit) {
    val state = rememberScrollState()
    val gap = lookLabelledGap()
    val rows = remember(gap) { Rows(gap) }
    val under = with(LocalDensity.current) { UNDER_ROWS.roundToPx() }
    val hidden = remember(state, under) { RowsToScroll(state, under) }
    Column(
        (if (form.live == null) Modifier.endsInARow(rows).fadingEnds(hidden) else Modifier)
            .verticalScroll(state)
            .padding(top = ABOVE_ROWS, bottom = UNDER_ROWS),
        rows,
        content = fields,
    )
}

/** Remembers where the rows of a column are. */
private class Rows(gap: Dp, private val spaced: Arrangement.Vertical = Arrangement.spacedBy(gap)) :
    Arrangement.Vertical by spaced {
    private var places = emptyList<IntRange>()

    override fun Density.arrange(totalSize: Int, sizes: IntArray, outPositions: IntArray) {
        with(spaced) { arrange(totalSize, sizes, outPositions) }
        places = outPositions.zip(sizes) { from, size -> from..from + size }
    }

    /** The most of [room] that ends in a row, with enough of it to see and enough of it missing. */
    fun Density.cut(room: Int): Int {
        val above = ABOVE_ROWS.roundToPx()
        if (places.isEmpty() || above + places.last().last <= room) return room
        return places.asReversed().firstNotNullOfOrNull { row ->
            minOf(room, above + row.last - 20.dp.roundToPx()).takeIf { it - above - row.first >= 36.dp.roundToPx() }
        } ?: room
    }
}

/** Leaves off in one of [rows] if there is no room for all: between two of them it looks like the end. */
private fun Modifier.endsInARow(rows: Rows) = layout { page, constraints ->
    var shown = page.measure(constraints)
    if (constraints.hasBoundedHeight) {
        // Known once measured. What is in the page is as high either way
        val room = with(rows) { cut(constraints.maxHeight) }
        if (room < shown.height) shown = page.measure(constraints.copy(minHeight = 0, maxHeight = room))
    }
    layout(shown.width, shown.height) { shown.place(0, 0) }
}

/** Has more to show only if it is more than the room [under] the last row. */
private class RowsToScroll(private val state: ScrollState, private val under: Int) : ScrollableState by state {
    override val canScrollForward: Boolean get() = state.maxValue - state.value > under
}

private val ABOVE_ROWS = 4.dp
private val UNDER_ROWS = 12.dp

/** Whose a value is, for the label of its field. */
@Immutable
internal class Mark(val text: String, val spoken: String)

@Composable
internal fun EditForm.markOf(edit: Edit<*>?): Mark? = if (edit == null) null else markOf(edit.from)

@Composable
internal fun EditForm.markOf(origin: Origin?): Mark {
    val name = actions.nameOf(origin)
    return if (name == null) {
        stringResource(MR.strings.neiro_edit_edited).let { Mark(it, it) }
    } else {
        Mark(name, stringResource(MR.strings.neiro_edit_from, name))
    }
}

@Composable
internal fun <T> EditForm.markOf(field: ManyField<T>): Mark? =
    if (field.isEdited(series.edits)) markOf(field.origin(series)) else null

/** A field that opens a page or a menu; [icon] says which. */
@Composable
internal fun PickField(
    name: String,
    value: String,
    mark: Mark?,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyMedium,
    maxLines: Int = 1,
) = lookLabelled(
    name,
    modifier.clip(RoundedCornerShape(4.dp)).clickable(role = Role.Button, onClick = onClick),
    mark?.text,
    mark?.spoken,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        val text = value.ifEmpty { stringResource(MR.strings.action_add) }
        Text(
            text = text,
            modifier = Modifier.weight(1f),
            color = if (value.isEmpty()) lookColors.mid else lookColors.ink,
            style = appLook.fitted(style, text),
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
        Icon(icon, contentDescription = null, tint = lookColors.mid)
    }
}

/**
 * A field of the form that is typed in. What is typed stays as it is until [key] changes, which says that [text] is
 * something else now. [clean] leaves out what can't be in it. The caret starts at [caret], or the end.
 */
@Composable
internal fun TypeField(
    name: String,
    text: String,
    key: Any,
    onText: (String) -> Unit,
    onFocus: (Boolean) -> Unit,
    isLive: Boolean,
    keyboard: KeyboardOptions,
    onKey: () -> Unit,
    modifier: Modifier = Modifier,
    mark: Mark? = null,
    isWrong: Boolean = false,
    placeholder: String = "",
    style: TextStyle = MaterialTheme.typography.bodyLarge,
    maxLines: Int = Int.MAX_VALUE,
    clean: (String) -> String = { it.replace('\n', ' ') },
    canClear: Boolean = true,
    caret: Int = text.length,
) {
    val typed = remember { TypedText(text, caret, key, onText) }
    SideEffect { typed.drawn(key, onText) }
    LaunchedEffect(key) { typed.follow(text, key, onText) }
    LaunchedEffect(typed) { snapshotFlow { typed.state.text.toString() }.collect { typed.tell() } }
    val isBlank by remember { derivedStateOf { typed.state.text.isEmpty() } }
    val fitted = appLook.fitted(style, if (isBlank) placeholder else text)
    var isFocused by remember { mutableStateOf(false) }
    BasicTextField(
        state = typed.state,
        modifier = modifier.onFocusChanged {
            if (it.isFocused == isFocused) return@onFocusChanged
            isFocused = it.isFocused
            typed.tell()
            onFocus(it.isFocused)
        },
        inputTransformation = {
            val now = asCharSequence().toString()
            val cleaned = clean(now)
            if (cleaned != now) replace(0, length, cleaned)
        },
        textStyle = fitted.copy(color = lookColors.ink),
        keyboardOptions = keyboard,
        // The keyboard's own key ends a line there
        onKeyboardAction = if (keyboard.imeAction == ImeAction.Default) {
            null
        } else {
            KeyboardActionHandler {
                typed.tell()
                onKey()
            }
        },
        lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = maxLines),
        cursorBrush = SolidColor(lookColors.accent),
        decorator = { input ->
            lookLabelled(name, Modifier, mark?.text, mark?.spoken, isLive, isWrong) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        if (isBlank) Text(placeholder, color = lookColors.mid, style = fitted)
                        input()
                    }
                    if (canClear && isLive && !isBlank) Clear(Modifier.size(24.dp), typed.state::clearText)
                }
            }
        },
    )
}

/** What stands in a field while it is typed in, which [onText] of the same [key] is told of. */
@Stable
private class TypedText(text: String, caret: Int, private var key: Any, private var onText: (String) -> Unit) {
    val state = TextFieldState(text, TextRange(caret))
    private var told = text

    /** Before a visit to the field ends too: what was typed last mustn't come after it. */
    fun tell() {
        val now = state.text.toString()
        if (now == told) return
        told = now
        onText(now)
    }

    /** With another [key] what stands here is still the old one's, until [follow]. */
    fun drawn(key: Any, onText: (String) -> Unit) {
        if (key == this.key) this.onText = onText
    }

    fun follow(text: String, key: Any, onText: (String) -> Unit) {
        this.key = key
        this.onText = onText
        if (state.text.toString() == text) return
        told = text
        state.setTextAndPlaceCursorAtEnd(text)
    }
}

/** Takes no more than [modifier] gives it, and is as large to the finger as it has to be. */
@Composable
private fun Clear(modifier: Modifier, onClick: () -> Unit) = Box(modifier, contentAlignment = Alignment.Center) {
    IconButton(onClick, Modifier.requiredSize(48.dp)) {
        Icon(MaterialSymbols.Rounded.Close, stringResource(MR.strings.neiro_story_clear), tint = lookColors.mid)
    }
}

/** The field on top of a page, for something to add or to find. */
@Composable
internal fun TopField(
    text: String,
    placeholder: String,
    onText: (String) -> Unit,
    keyAction: ImeAction,
    onKey: () -> Unit,
    onFocus: (Boolean) -> Unit = {},
) {
    var isFocused by remember { mutableStateOf(false) }
    val look = lookField(isFocused)
    val style = MaterialTheme.typography.bodyLarge
    val colors = lookColors
    // The sheet has the color fields have elsewhere
    val ground = when (look?.container) {
        null -> lerp(colors.panel, colors.ink, 0.08f)
        colors.panel -> colors.bg
        else -> look.container
    }
    // Without a ground its words stand in line with the page's
    val margin = if (ground == Color.Transparent) appLook.margin - 16.dp else appLook.margin
    TextField(
        value = text,
        onValueChange = onText,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = margin)
            .padding(top = 4.dp, bottom = 8.dp)
            .heightIn(min = 52.dp)
            .then(look?.modifier ?: Modifier)
            .onFocusChanged {
                if (it.isFocused == isFocused) return@onFocusChanged
                isFocused = it.isFocused
                onFocus(it.isFocused)
            },
        textStyle = style,
        placeholder = { Text(placeholder, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        trailingIcon = if (text.isEmpty()) {
            null
        } else {
            {
                IconButton(onClick = { onText("") }) {
                    Icon(MaterialSymbols.Rounded.Close, stringResource(MR.strings.neiro_story_clear))
                }
            }
        },
        singleLine = true,
        shape = look?.shape ?: RoundedCornerShape(26.dp),
        keyboardOptions = KeyboardOptions(imeAction = keyAction),
        keyboardActions = KeyboardActions { onKey() },
        colors = TextFieldDefaults.colors(
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            focusedContainerColor = ground,
            unfocusedContainerColor = ground,
        ),
    )
}
