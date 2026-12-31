package neiro.details

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import dev.icerock.moko.resources.StringResource
import eu.kanade.presentation.components.DropdownMenu
import eu.kanade.tachiyomi.util.system.launchOrToast
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.KeyboardArrowRight
import mihon.icons.materialsymbols.rounded.KeyboardArrowDown
import neiro.chapters.ChoiceRow
import neiro.covers.CoverLinkDialog
import neiro.look.LookLabelText
import neiro.look.appLook
import neiro.look.dotted
import neiro.look.lookColors
import neiro.look.lookLabelled
import neiro.look.lookLabelledGap
import neiro.look.wholeWindow
import neiro.preview.appLocale
import neiro.preview.percent
import neiro.preview.statusText
import neiro.story.Quiet
import neiro.story.Word
import tachiyomi.domain.manga.model.MangaStatus
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import java.text.NumberFormat

/** What a series is to most: its cover, names, tags and summary; the rest is a tap further. */
@Composable
internal fun EditMainPage(form: EditForm) = Column(
    Modifier.verticalScroll(rememberScrollState()).padding(top = 4.dp, bottom = 12.dp),
    verticalArrangement = Arrangement.spacedBy(lookLabelledGap()),
) {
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
    val name = stringResource(MR.strings.manga_cover)
    appLook.cover(
        form.draft.picture,
        TypedField.TITLE.shown(form.series),
        Modifier.width(COVER).semantics { contentDescription = name }.clickable(
            role = Role.Button,
            onClickLabel = stringResource(MR.strings.neiro_cover_file),
            onClick = picker.onFile,
        ),
    )
    Column(Modifier.weight(1f).heightIn(min = COVER * 1.5f), verticalArrangement = Arrangement.SpaceBetween) {
        Column {
            val isOwn = form.draft.cover != null
            val mark = if (isOwn) form.markOf(origin = null) else null
            LookLabelText(name, mark = mark?.text)
            PictureWords(picker, onNone = null, onReset = form.actions::resetCover.takeIf { isOwn })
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
        values.forEach { value ->
            DropdownMenuItem(
                text = {
                    Text(
                        text = text(value),
                        color = if (value == shown) lookColors.accent else lookColors.ink,
                        style = MaterialTheme.typography.bodyLarge,
                    )
                },
                trailingIcon = if (value == field.given(form.series.given)) {
                    { Quiet(stringResource(MR.strings.neiro_chapters_source)) }
                } else {
                    null
                },
                onClick = {
                    isOpen = false
                    form.actions.done { field.set(it, value) }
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
        Row(
            Modifier.padding(horizontal = appLook.margin).height(IntrinsicSize.Max),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            fields.forEach { (field, name) -> Input(form, field, name, Modifier.weight(1f).fillMaxHeight()) }
        }
        fields.forEach { (field) -> Offers(form, field) }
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
        onText = { text -> form.actions.typed { field.set(it, text) } },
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
private fun TypedField.figure(digits: String): String {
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

/** A value to take for a field, and [who] has it; [from] is kept with it. */
private class Offer(val text: String, val who: String?, val from: Origin? = null)

/** What the field being typed in could be: a tap takes it. */
@Composable
private fun Offers(form: EditForm, field: TypedField) {
    if (field != form.live) return
    val series = form.series
    val source = stringResource(MR.strings.neiro_chapters_source)
    val offers = remember(series, field, source) {
        buildList {
            field.given(series).takeIf(String::isNotEmpty)?.let { add(Offer(it, source)) }
            if (field == TypedField.TITLE) ManyField.Titles.shown(series).forEach { add(Offer(it, who = null)) }
        }.distinctBy { it.text }
    }
    val now = field.shown(series)
    Column(Modifier.padding(top = 3.dp)) {
        offers.forEach { offer ->
            ChoiceRow(
                selected = offer.text == now,
                title = field.figure(offer.text),
                onClick = {
                    form.actions.picked { field.set(it, offer.text, offer.from) }
                    form.goOn()
                },
                modifier = Modifier.padding(horizontal = appLook.margin, vertical = 6.dp),
                subtitle = offer.who,
                maxLines = 3,
            )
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
