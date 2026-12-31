package neiro.details

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import dev.icerock.moko.resources.StringResource
import eu.kanade.presentation.components.DropdownMenu
import eu.kanade.tachiyomi.util.system.launchOrToast
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.KeyboardArrowRight
import mihon.icons.materialsymbols.rounded.KeyboardArrowDown
import neiro.covers.CoverLinkDialog
import neiro.look.LookLabelText
import neiro.look.appLook
import neiro.look.dotted
import neiro.look.lookColors
import neiro.look.lookLabelled
import neiro.look.wholeWindow
import neiro.preview.appLocale
import neiro.preview.percent
import neiro.preview.statusText
import neiro.story.Quiet
import neiro.story.Word
import tachiyomi.domain.manga.model.MangaStatus
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import java.text.NumberFormat

/** What a series is to most: its cover, names, tags and summary; the rest is a tap further. */
@Composable
internal fun EditMainPage(form: EditForm) = FieldsPage(form) {
    CoverAndStatus(form)
    Typed(form, TypedField.TITLE, MR.strings.title, style = MaterialTheme.typography.titleLarge)
    Beside(form, listOf(TypedField.AUTHOR to MR.strings.author, TypedField.ARTIST to MR.strings.artist))
    ListField(form, ManyField.Tags, EditPage.TAGS, maxLines = 2)
    Typed(form, TypedField.SUMMARY, MR.strings.preview_summary, style = MaterialTheme.typography.bodyMedium)
    val edited = moreEdits(form.series)
    val names = listOf(
        MR.strings.neiro_edit_banner,
        MR.strings.preview_other_titles,
        MR.strings.preview_original_language,
        MR.strings.preview_language,
        MR.strings.preview_content_rating,
        MR.strings.preview_links,
        MR.strings.neiro_edit_info,
        MR.strings.preview_rating,
        MR.strings.neiro_edit_votes,
        MR.strings.preview_views,
        MR.strings.preview_likes,
        MR.strings.preview_followers,
    )
    PickField(
        name = stringResource(MR.strings.label_more),
        value = names.map { stringResource(it) }.dotted(),
        mark = if (edited.isEmpty()) null else form.markOf(edited.distinct().singleOrNull()),
        icon = MaterialSymbols.AutoMirroredRounded.KeyboardArrowRight,
        onClick = { form.open(EditPage.MORE) },
        modifier = Modifier.padding(horizontal = appLook.margin),
    )
}

@Composable
private fun CoverAndStatus(form: EditForm) = Row(
    Modifier.padding(horizontal = appLook.margin),
    horizontalArrangement = Arrangement.spacedBy(16.dp),
) {
    val picker = rememberPicturePicker(MR.strings.action_edit_cover, form.actions::setCover)
    val choices = form.choices(PictureKind.COVER)
    val name = stringResource(MR.strings.manga_cover)
    appLook.cover(
        form.draft.picture,
        TypedField.TITLE.shown(form.series),
        Modifier.width(COVER).semantics { contentDescription = name }.clickable(
            role = Role.Button,
            onClickLabel = choices ?: stringResource(MR.strings.neiro_cover_file),
            onClick = if (choices == null) picker.onFile else ({ form.open(EditPage.COVER) }),
        ),
    )
    Column(Modifier.weight(1f).heightIn(min = COVER * 1.5f), verticalArrangement = Arrangement.SpaceBetween) {
        Column {
            val own = form.draft.cover
            val mark = own?.let { form.markOf(it.from) }
            LookLabelText(name, mark = mark?.text, spokenMark = mark?.spoken)
            val onReset = form.actions::resetCover.takeIf { own != null }
            if (choices == null) {
                PictureWords(picker, onNone = null, onReset)
            } else {
                PictureWords(choices, { form.open(EditPage.COVER) }, onNone = null, onReset)
            }
        }
        MenuField(
            form,
            OneField.Status,
            name = MR.strings.preview_status,
            values = MangaStatus.entries,
            text = { statusText(it) ?: stringResource(MR.strings.unknown) },
        )
    }
}

/** The ways to another picture. */
@Composable
internal fun PictureWords(picker: PicturePicker, onNone: (() -> Unit)?, onReset: (() -> Unit)?) =
    FlowRow(Modifier.offset(x = -WORD_EDGE)) {
        val accent = lookColors.accent
        Word(stringResource(MR.strings.neiro_cover_file), picker.onFile, color = accent)
        Word(stringResource(MR.strings.neiro_copy_link), picker.onLink, color = accent)
        onNone?.let { Word(stringResource(MR.strings.none), it, color = accent) }
        onReset?.let { Word(stringResource(MR.strings.action_reset), it) }
    }

/** The way to the pictures there are, [choices] being how many. */
@Composable
internal fun PictureWords(choices: String, onOpen: () -> Unit, onNone: (() -> Unit)?, onReset: (() -> Unit)?) =
    FlowRow(Modifier.offset(x = -WORD_EDGE)) {
        Word(choices, onOpen, color = lookColors.accent)
        onNone?.let { Word(stringResource(MR.strings.none), it, color = lookColors.accent) }
        onReset?.let { Word(stringResource(MR.strings.action_reset), it) }
    }

/** How many pictures of a [kind] there are, null while a tracker has none to add. */
@Composable
internal fun EditForm.choices(kind: PictureKind): String? {
    val count = remember(draft, kind) { if (draft.load?.told.isNullOrEmpty()) 0 else draft.choices(kind).size }
    if (count < 2) return null
    val words = if (kind == PictureKind.COVER) MR.plurals.neiro_edit_covers else MR.plurals.neiro_edit_banners
    return pluralStringResource(words, count, count)
}

internal class PicturePicker(val onFile: () -> Unit, val onLink: () -> Unit)

/** Asks for a picture on the phone, or for the link of one under [title]. */
@Composable
internal fun rememberPicturePicker(title: StringResource, onPick: (PictureFrom) -> Unit): PicturePicker {
    val context = LocalContext.current
    val files = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) onPick(PictureFrom.Phone(uri))
    }
    var isLinkOpen by rememberSaveable { mutableStateOf(false) }
    if (isLinkOpen) CoverLinkDialog({ onPick(PictureFrom.Web(it)) }, title) { isLinkOpen = false }
    return remember(files, context) {
        PicturePicker({ files.launchOrToast(context, "image/*") }, { isLinkOpen = true })
    }
}

/** A list, which has a page of its own. */
@Composable
internal fun <T> ListField(form: EditForm, field: ManyField<T>, page: EditPage, maxLines: Int = 1) = PickField(
    name = stringResource(page.title),
    value = field.shown(form.series).map { line ->
        // Of a link only its name; what a fact says is the fact
        val parts = field.parts(line)
        if (page == EditPage.LINKS) parts.first() else parts.joinToString(" ")
    }.dotted(),
    mark = form.markOf(field),
    icon = MaterialSymbols.AutoMirroredRounded.KeyboardArrowRight,
    onClick = { form.open(page) },
    modifier = Modifier.padding(horizontal = appLook.margin),
    maxLines = maxLines,
)

/** One of a few [values], from a menu under the field; the source's says so. */
@Composable
internal fun <T> MenuField(
    form: EditForm,
    field: OneField<T>,
    name: StringResource,
    values: List<T>,
    modifier: Modifier = Modifier,
    text: @Composable (T) -> String,
) = Box(modifier) {
    var isOpen by remember { mutableStateOf(false) }
    var width by remember { mutableIntStateOf(0) }
    val shown = field.shown(form.series)
    PickField(
        name = stringResource(name),
        value = text(shown),
        mark = form.markOf(field.edit(form.series.edits)),
        icon = MaterialSymbols.Rounded.KeyboardArrowDown,
        onClick = { isOpen = true },
        modifier = Modifier.onSizeChanged { width = it.width },
        style = MaterialTheme.typography.bodyLarge,
    )
    DropdownMenu(
        expanded = isOpen,
        onDismissRequest = { isOpen = false },
        modifier = Modifier.width(with(LocalDensity.current) { width.toDp() }),
        offset = DpOffset(0.dp, 4.dp),
    ) {
        val voices = remember(form.draft, field) { field.voices(form.draft) }
        values.forEach { value ->
            val voice = voices.find { it.value == value }
            DropdownMenuItem(
                text = {
                    Text(
                        text = text(value),
                        color = if (value == shown) lookColors.accent else lookColors.ink,
                        style = MaterialTheme.typography.bodyLarge,
                    )
                },
                trailingIcon = voice?.let { { Quiet(form.namesOf(it)) } },
                onClick = {
                    isOpen = false
                    form.actions.done { field.set(it, value, voice?.who?.first()) }
                },
                modifier = Modifier.semantics { selected = value == shown },
            )
        }
    }
}

/** Fields beside each other where they have the room, with what is offered for the one typed in under them. */
@Composable
internal fun Beside(form: EditForm, fields: List<Pair<TypedField, StringResource>>) {
    if (!hasTwoColumns()) return fields.forEach { (field, name) -> Typed(form, field, name) }
    Revealed(fields.any { it.first == form.live }) {
        EvenColumns {
            fields.forEach { (field, name) -> Input(form, field, name, Modifier) }
        }
        fields.forEach { (field) -> Offers(form, field) }
    }
}

/**
 * [fields] beside each other, as wide and as high as one another. A Row asks how high they are for a width that it
 * rounds up, and may give one a pixel less: then its last word goes on a line there is no room for.
 */
@Composable
internal fun EvenColumns(fields: @Composable () -> Unit) =
    Layout(fields, Modifier.padding(horizontal = appLook.margin)) { columns, constraints ->
        val between = columns.size - 1
        val width = (constraints.maxWidth - 16.dp.roundToPx() * between) / columns.size
        val height = columns.maxOf { it.maxIntrinsicHeight(width) }
        val each = columns.map { it.measure(Constraints.fixed(width, height)) }
        layout(constraints.maxWidth, height) {
            each.forEachIndexed { at, one -> one.placeRelative((constraints.maxWidth - width) * at / between, 0) }
        }
    }

@Composable
internal fun hasTwoColumns(): Boolean = minOf(wholeWindow().width, 460.dp) / LocalDensity.current.fontScale > 340.dp

/** A field typed in where it stands, with what is offered for it under it meanwhile. */
@Composable
internal fun Typed(
    form: EditForm,
    field: TypedField,
    name: StringResource,
    style: TextStyle = MaterialTheme.typography.bodyLarge,
) = Revealed(field == form.live) {
    Input(form, field, name, Modifier.padding(horizontal = appLook.margin), style)
    Offers(form, field)
}

@Composable
private fun Input(
    form: EditForm,
    field: TypedField,
    name: StringResource,
    modifier: Modifier,
    style: TextStyle = MaterialTheme.typography.bodyLarge,
) = Column(modifier) {
    val isLive = field == form.live
    val series = form.series
    val isSummary = field == TypedField.SUMMARY
    val shown = field.shown(series)
    val edit = field.edit(series.edits)
    // Where a tap on the summary, which only shows a few lines till then, set the caret
    var caret by remember { mutableStateOf<Int?>(null) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(caret) { if (caret != null) focus.requestFocus() }
    if (isSummary && caret == null) {
        SummaryAtRest(stringResource(name), shown, form.markOf(edit), style) { caret = it }
        return@Column
    }
    val text = if (isLive) shown else field.figure(shown)
    TypeField(
        name = stringResource(name),
        text = text,
        // What is typed goes by itself, all else that changes the field from here
        key = Triple(form.session.id, form.session.revision, text.takeIf { !isLive }),
        onText = { text -> form.typed(field) { field.set(it, text) } },
        onFocus = { isFocused ->
            form.onFocus(field, isFocused)
            if (!isFocused) caret = null
        },
        isLive = isLive,
        keyboard = KeyboardOptions(
            capitalization = if (isSummary) KeyboardCapitalization.Sentences else KeyboardCapitalization.Words,
            keyboardType = if (field.isNumber) KeyboardType.Number else KeyboardType.Text,
            imeAction = if (isSummary) ImeAction.Default else form.keyAction,
        ),
        onKey = { form.goOn() },
        modifier = Modifier.focusRequester(focus),
        mark = form.markOf(edit),
        placeholder = if (field == TypedField.TITLE) field.given(series) else stringResource(MR.strings.action_add),
        style = style,
        maxLines = if (isSummary) summaryLines() else Int.MAX_VALUE,
        clean = if (isSummary) ({ it }) else ({ field.typed(it.replace('\n', ' ')) }),
        canClear = !field.isNumber,
        caret = caret ?: shown.length,
    )
    // The source's goes on counting beside an own one
    val given = field.given(series)
    if (field.isNumber && !isLive && edit != null && edit.from == null && given.isNotEmpty()) {
        Quiet(
            "${stringResource(MR.strings.neiro_chapters_source)} ${field.figure(given)}",
            Modifier.padding(top = 6.dp),
        )
    }
}

/** The first lines of the summary; a tap edits it there. A field would scroll in itself instead of the page. */
@Composable
private fun SummaryAtRest(name: String, text: String, mark: Mark?, style: TextStyle, onEdit: (caret: Int) -> Unit) {
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val edits by rememberUpdatedState(onEdit)
    val words = text.ifEmpty { stringResource(MR.strings.action_add) }
    lookLabelled(
        name,
        Modifier
            .clickable(onClickLabel = stringResource(MR.strings.action_edit)) { edits(text.length) }
            .semantics(mergeDescendants = true) {},
        mark?.text,
        mark?.spoken,
    ) {
        Text(
            text = words,
            modifier = Modifier.fillMaxWidth().pointerInput(text) {
                detectTapGestures { at -> edits(layout?.getOffsetForPosition(at)?.coerceAtMost(text.length) ?: 0) }
            },
            color = if (text.isEmpty()) lookColors.mid else lookColors.ink,
            style = appLook.fitted(style, words),
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { layout = it },
        )
    }
}

/** All there is room for over the keyboard. */
@Composable
private fun summaryLines(): Int = if (wholeWindow().height < 700.dp) 4 else 8

/** A number as it is read. */
@Composable
internal fun TypedField.figure(digits: String): String {
    val locale = appLocale()
    return remember(this, digits, locale) {
        val number = digits.takeIf { isNumber }?.toLongOrNull()
        when {
            number == null -> digits
            this == TypedField.RATING -> percent(number.toInt(), locale)
            else -> NumberFormat.getIntegerInstance(locale).format(number)
        }
    }
}

/** [content] scrolled to while it [isLive], as the keyboard comes. */
@Composable
private fun Revealed(isLive: Boolean, content: @Composable () -> Unit) {
    val requester = remember { BringIntoViewRequester() }
    val keyboard = WindowInsets.ime
    val density = LocalDensity.current
    LaunchedEffect(isLive) {
        if (isLive) snapshotFlow { keyboard.getBottom(density) }.collect { requester.bringIntoView() }
    }
    Column(Modifier.bringIntoViewRequester(requester)) { content() }
}

private val COVER: Dp = 92.dp
