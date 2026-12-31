package neiro.details

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.icerock.moko.resources.StringResource
import dev.zacsweers.metrox.viewmodel.metroViewModel
import eu.kanade.presentation.components.AdaptiveSheet
import eu.kanade.presentation.components.UpIcon
import mihon.presentation.core.util.isTabletUi
import neiro.look.appLook
import neiro.look.lookColors
import neiro.look.lookMotion
import neiro.story.Quiet
import neiro.story.Word
import neiro.track.MANGABAKA
import neiro.track.MaterialHandle
import neiro.track.underClock
import neiro.ui.BackHidesKeyboard
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/** The editor's pages, each with the one behind it. */
internal enum class EditPage(val title: StringResource, val behind: EditPage?) {
    MAIN(MR.strings.neiro_edit_details, null),
    MORE(MR.strings.label_more, MAIN),
    COVER(MR.strings.manga_cover, MAIN),
    SEARCH(MR.strings.neiro_edit_load_from, MAIN),
    BANNER(MR.strings.neiro_edit_banner, MORE),
    TAGS(MR.strings.neiro_edit_tags, MAIN),
    TITLES(MR.strings.preview_other_titles, MORE),
    LINKS(MR.strings.preview_links, MORE),
    INFO(MR.strings.neiro_edit_info, MORE),
    ORIGINAL_LANGUAGE(MR.strings.preview_original_language, MORE),
    LANGUAGE(MR.strings.preview_language, MORE),
    ;

    /** A list, as high as there is room; the others have the fields and are as high as those. */
    val isList: Boolean get() = this != MAIN && this != MORE
}

/** The editor of the screen this is on, and its sheet. */
@Composable
fun rememberDetailsEditor(): EditDetailsViewModel = metroViewModel<EditDetailsViewModel>().also { EditDetailsSheet(it) }

/** The series [model] edits, as long as there is one. */
@Composable
private fun EditDetailsSheet(model: EditDetailsViewModel) {
    val state by model.state.collectAsStateWithLifecycle()
    val session = state.session ?: return
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { model.stopped() }
    AdaptiveSheet(onDismissRequest = model::close) {
        var page by rememberSaveable { mutableStateOf(EditPage.MAIN) }
        EditDetailsContent(session, state.tags, page, { page = it }, model)
    }
}

/** A [page] of the editor. [tags]: what the library has, for what is typed. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EditDetailsContent(
    session: EditSession,
    tags: List<String>,
    page: EditPage,
    onPage: (EditPage) -> Unit,
    actions: EditActions,
) {
    val draft = session.draft ?: return
    val focus = LocalFocusManager.current
    var live by remember { mutableStateOf<TypedField?>(null) }
    // Something without a field of its own to say so is typed in, on a list's page
    var isWriting by remember { mutableStateOf(false) }
    val form = EditForm(
        session,
        draft,
        actions,
        live,
        onFocus = { field, isFocused ->
            if (isFocused) {
                live = field
            } else {
                if (live == field) live = null
                actions.left()
            }
        },
        onPage,
        focus,
    )
    val title = if (page == EditPage.SEARCH) stringResource(page.title, MANGABAKA) else stringResource(page.title)
    val languages = rememberLanguages(draft, isNear = page.behind == EditPage.MORE || page == EditPage.MORE)
    val isTablet = isTabletUi()
    // On a tablet the dialog around it leaves off at the screen's edges
    val most = when {
        !isTablet -> underClock()
        page.isList -> 720.dp
        else -> Dp.Unspecified
    }

    BackHandler(enabled = page.behind != null) { page.behind?.let(form::open) }
    BackHandler(enabled = live != null || isWriting) { focus.clearFocus() }
    BackHidesKeyboard()
    KeyboardTakesFocus()

    Column(
        Modifier
            .heightIn(max = most)
            .then(if (page.isList) Modifier.fillMaxHeight() else Modifier)
            .windowInsetsPadding(
                WindowInsets.safeDrawing.only(if (isTablet) WindowInsetsSides.Vertical else WindowInsetsSides.Bottom),
            )
            .semantics { paneTitle = title },
    ) {
        if (isTablet) Spacer(Modifier.height(12.dp)) else MaterialHandle()
        Head(form, page, title)
        Crossfade(
            page,
            Modifier.weight(1f, fill = page.isList),
            animationSpec = lookMotion.swap,
            label = "page",
        ) { shown ->
            when (shown) {
                EditPage.MAIN -> EditMainPage(form)

                EditPage.MORE -> EditMorePage(form)

                EditPage.COVER -> EditPicturesPage(form, PictureKind.COVER)

                EditPage.BANNER -> EditPicturesPage(form, PictureKind.BANNER)

                EditPage.SEARCH -> EditSearchPage(form)

                EditPage.TAGS -> EditTagsPage(form, tags) { isWriting = it }

                EditPage.TITLES -> EditLinesPage(form, ManyField.Titles, listOf(MR.strings.name)) { isWriting = it }

                EditPage.LINKS -> EditLinesPage(
                    form,
                    ManyField.Links,
                    listOf(MR.strings.name, MR.strings.neiro_copy_link),
                ) { isWriting = it }

                EditPage.INFO -> EditLinesPage(
                    form,
                    ManyField.Info,
                    listOf(MR.strings.name, MR.strings.neiro_edit_value),
                ) { isWriting = it }

                EditPage.ORIGINAL_LANGUAGE -> EditLanguagePage(form, OneField.OriginalLanguage, languages) {
                    isWriting =
                        it
                }

                EditPage.LANGUAGE -> EditLanguagePage(form, OneField.Language, languages) { isWriting = it }
            }
        }
        if (!page.isList && live == null) EditFoot(form)
    }
}

/** Which page and series this is, and the ways on and back. */
@Composable
private fun Head(form: EditForm, page: EditPage, title: String) = Row(
    Modifier
        .fillMaxWidth()
        .padding(
            start = if (page.behind == null) appLook.margin else 4.dp,
            end = appLook.margin - WORD_EDGE,
        )
        .heightIn(min = 56.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    val session = form.session
    page.behind?.let { behind -> IconButton(onClick = { form.open(behind) }) { UpIcon() } }
    Column(Modifier.weight(1f)) {
        Text(
            text = title,
            modifier = Modifier.semantics { heading() },
            color = lookColors.ink,
            style = appLook.fitted(MaterialTheme.typography.titleLarge, title),
        )
        if (session.isRun) {
            val place = stringResource(MR.strings.neiro_uploads_coverage, session.at + 1, session.ids.size)
            Quiet(if (page.behind == null) place else "$place · ${TypedField.TITLE.shown(form.series)}")
        }
    }
    if (session.canUndo) {
        Word(stringResource(MR.strings.neiro_action_undo), form.actions::undo, color = lookColors.accent)
    }
    if (page.behind == null || session.isRun) {
        val isLast = session.isLast
        Word(
            stringResource(if (isLast) MR.strings.neiro_done else MR.strings.neiro_edit_next),
            if (isLast) form.actions::close else form.actions::next,
            color = lookColors.accent,
        )
    }
}

/** A field lets go once the keyboard is closed, so that no cursor stays and the visit to it is over. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KeyboardTakesFocus() {
    val focus = LocalFocusManager.current
    val isVisible = WindowInsets.isImeVisible
    var wasVisible by remember { mutableStateOf(false) }
    LaunchedEffect(isVisible) {
        if (!isVisible && wasVisible) focus.clearFocus()
        wasVisible = isVisible
    }
}

/** What a [Word] has beside it. */
internal val WORD_EDGE = 12.dp
