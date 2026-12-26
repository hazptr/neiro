package neiro.chapters

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.icerock.moko.resources.StringResource
import eu.kanade.presentation.manga.SetAsDefaultDialog
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.KeyboardArrowRight
import mihon.icons.materialsymbols.rounded.ArrowDownward
import mihon.icons.materialsymbols.rounded.ArrowUpward
import mihon.icons.materialsymbols.rounded.Check
import mihon.icons.materialsymbols.rounded.Group
import mihon.icons.materialsymbols.rounded.RestartAlt
import neiro.look.LookChip
import neiro.look.Switch
import neiro.look.appLook
import neiro.look.lookSegments
import neiro.preview.ChapterLanguageDisplay
import neiro.uploads.ChapterUploads
import tachiyomi.core.common.preference.TriState
import tachiyomi.domain.manga.model.Manga
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/**
 * The series page's chapter settings as one bottom sheet of [sections] (those that apply to the title). With more than
 * one it has a title and a footer, and rests collapsed to Groups, Show and Languages or fully open. A single section's
 * sheet fits its content, titled with the section's name, and closes with Done; that of Groups opens at [groupAt].
 * Changes apply at once.
 */
@Composable
fun ChapterSheet(
    state: ChapterSheetState,
    actions: ChapterSheetActions,
    onDismissRequest: () -> Unit,
    sections: Set<ChapterSheetSection> = ChapterSheetSection.all,
    groupAt: String? = null,
) {
    var showSetAsDefault by rememberSaveable { mutableStateOf(false) }
    var showGroups by rememberSaveable { mutableStateOf(false) }
    if (sections.size == 1) {
        val section = sections.single()
        StopsSheet(
            onDismissRequest = onDismissRequest,
            collapsedBody = null,
            header = {
                TitleRow(
                    title = stringResource(section.title),
                    activeCount = 0,
                    action = { SectionAction(section, state, actions) },
                )
            },
            body = {
                if (section == ChapterSheetSection.GROUPS) {
                    GroupListSection(state, actions, groupAt)
                } else if (section in state.sections(sections)) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        CompositionLocalProvider(LocalSectionHeading provides false) {
                            SectionContent(section, state, actions, onOpenGroups = {})
                        }
                    }
                }
            },
            footer = { hide -> SingleSectionFooter(section, state, actions, onDone = hide) },
        )
    } else {
        // Where each section the collapsed sheet shows ends in the body
        val collapsedBottoms = remember { mutableStateMapOf<ChapterSheetSection, Int>() }
        val shown = state.sections(sections)
        StopsSheet(
            onDismissRequest = onDismissRequest,
            collapsedBody = { collapsedBottoms.filterKeys { it in shown }.values.maxOrNull() ?: 0 },
            header = { TitleRow(title = stringResource(MR.strings.chapters), activeCount = state.activeCount) },
            body = {
                Column(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = 16.dp),
                ) {
                    shown.forEachIndexed { index, section ->
                        if (index > 0 && section in DividedSections) {
                            HorizontalDivider(modifier = Modifier.padding(horizontal = SheetInset, vertical = 8.dp))
                        }
                        Column(
                            modifier = Modifier.onPlaced {
                                if (section in CollapsedSections) {
                                    collapsedBottoms[section] = (it.positionInParent().y + it.size.height).toInt()
                                }
                            },
                        ) {
                            SectionContent(section, state, actions, onOpenGroups = { showGroups = true })
                        }
                    }
                }
            },
            footer = {
                Footer(onReset = actions.onReset, onUseForAll = { showSetAsDefault = true })
            },
        )
    }
    if (showGroups) {
        ChapterSheet(
            state = state,
            actions = actions,
            onDismissRequest = { showGroups = false },
            sections = setOf(ChapterSheetSection.GROUPS),
        )
    }
    if (showSetAsDefault) {
        SetAsDefaultDialog(
            onDismissRequest = { showSetAsDefault = false },
            onConfirmed = actions.onSetAsDefault,
        )
    }
}

/** [section]'s content in the full sheet, where Groups is the row that opens [onOpenGroups]. */
@Composable
private fun SectionContent(
    section: ChapterSheetSection,
    state: ChapterSheetState,
    actions: ChapterSheetActions,
    onOpenGroups: () -> Unit,
) {
    when (section) {
        ChapterSheetSection.SHOW -> ShowSection(state, actions)
        ChapterSheetSection.LANGUAGES -> LanguagesSection(state, actions)
        ChapterSheetSection.GROUPS -> GroupsRow(state, onClick = onOpenGroups)
        ChapterSheetSection.SORT -> SortSection(state, actions)
        ChapterSheetSection.DISPLAY -> DisplaySection(state, actions)
    }
}

internal val ChapterSheetSection.title: StringResource
    get() = when (this) {
        ChapterSheetSection.SHOW -> MR.strings.neiro_chapters_show
        ChapterSheetSection.LANGUAGES -> MR.strings.neiro_chapters_languages
        ChapterSheetSection.GROUPS -> MR.strings.neiro_chapters_groups
        ChapterSheetSection.SORT -> MR.strings.action_sort
        ChapterSheetSection.DISPLAY -> MR.strings.action_display
    }

/** Unread, Downloaded and Bookmarked, each cycling off, only, hide. */
@Composable
fun ShowSection(state: ChapterSheetState, actions: ChapterSheetActions) {
    Section(ChapterSheetSection.SHOW) {
        ScrollingChipRow {
            ShowChip(MR.strings.action_filter_unread, state.unread, onClick = actions.onUnread)
            ShowChip(
                MR.strings.label_downloaded,
                state.downloaded,
                onClick = actions.onDownloaded,
                enabled = !state.downloadedLocked,
            )
            ShowChip(MR.strings.action_filter_bookmarked, state.bookmarked, onClick = actions.onBookmarked)
        }
    }
}

/** One chip per language of the title, checked while its chapters show; a long press shows only that language. */
@Composable
fun LanguagesSection(state: ChapterSheetState, actions: ChapterSheetActions) {
    val haptics = LocalHapticFeedback.current
    val showOnly = stringResource(MR.strings.neiro_show_only)
    Section(ChapterSheetSection.LANGUAGES) {
        ChipRow {
            val keys = state.languages.map { it.first.key }
            state.languages.forEach { (language, label) ->
                val shown = language.key !in state.hiddenLanguages
                SheetChip(
                    label = label,
                    selected = shown,
                    role = Role.Checkbox,
                    icon = MaterialSymbols.Rounded.Check,
                    modifier = Modifier.semantics { toggleableState = ToggleableState(shown) },
                    onClick = {
                        val hidden = state.hiddenLanguages
                        actions.onLanguagesHidden(if (shown) hidden + language.key else hidden - language.key)
                    },
                    onLongClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        actions.onLanguagesHidden(solo(keys, state.hiddenLanguages, language.key))
                    },
                    onLongClickLabel = showOnly,
                )
            }
        }
    }
}

/** The full sheet's groups row: the uploads mode and how many groups show; [onClick] opens [GroupListSection]. */
@Composable
fun GroupsRow(state: ChapterSheetState, onClick: () -> Unit) {
    val groups = state.groups
    val mode = stringResource(
        when (groups.mode) {
            ChapterUploads.Mode.ALL_UPLOADS -> MR.strings.neiro_uploads_mode_all
            ChapterUploads.Mode.ONE_PER_CHAPTER -> MR.strings.neiro_uploads_mode_one
        },
    )
    val count = when {
        groups.total == 0 -> null
        groups.shown < groups.total ->
            stringResource(MR.strings.neiro_chapters_groups_shown, groups.shown, groups.total)
        else -> stringResource(MR.strings.neiro_chapters_groups_all_shown, groups.total)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .heightIn(min = 64.dp)
            .padding(start = SheetInset, end = 16.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(
            imageVector = MaterialSymbols.Rounded.Group,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(text = stringResource(MR.strings.neiro_chapters_groups), style = MaterialTheme.typography.bodyLarge)
            Text(
                text = listOfNotNull(mode, count).joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Icon(
            imageVector = MaterialSymbols.AutoMirroredRounded.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Mihon's sort modes as chips on one line, and the direction on the heading's line. */
@Composable
fun SortSection(state: ChapterSheetState, actions: ChapterSheetActions) {
    Section(ChapterSheetSection.SORT, action = { SectionAction(ChapterSheetSection.SORT, state, actions) }) {
        ScrollingChipRow {
            SheetChip(
                label = stringResource(MR.strings.neiro_story_from_place),
                selected = state.fromPlace,
                role = Role.RadioButton,
                modifier = Modifier.semantics { selected = state.fromPlace },
                onClick = { if (!state.fromPlace) actions.onFromPlace() },
            )
            SortModes.forEach { (label, mode) ->
                val selected = !state.fromPlace && state.sorting == mode
                SheetChip(
                    label = stringResource(label),
                    selected = selected,
                    role = Role.RadioButton,
                    modifier = Modifier.semantics { this.selected = selected },
                    onClick = { if (!selected) actions.onSort(mode) },
                )
            }
        }
    }
}

/** How the rows name the chapter and its language, and whether they show thumbnails. */
@Composable
fun DisplaySection(state: ChapterSheetState, actions: ChapterSheetActions) {
    Section(ChapterSheetSection.DISPLAY) {
        Segmented(
            label = MR.strings.neiro_chapters_chapter_title,
            options = DisplayModes,
            selected = state.displayMode,
            onSelect = actions.onDisplayMode,
        )
        Spacer(modifier = Modifier.height(12.dp))
        Segmented(
            label = MR.strings.neiro_chapter_language,
            options = LanguageDisplays,
            selected = state.languageDisplay,
            onSelect = actions.onLanguageDisplay,
        )
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = state.thumbnails, role = Role.Switch, onValueChange = actions.onThumbnails)
            .heightIn(min = 56.dp)
            .padding(horizontal = SheetInset),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(MR.strings.neiro_chapters_thumbnails),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
        )
        Switch(checked = state.thumbnails, onCheckedChange = null)
    }
}

/**
 * The control at the end of [section]'s heading: Sort's direction. In a sheet of its own the section has no heading,
 * and the sheet's title line carries it.
 */
@Composable
private fun SectionAction(section: ChapterSheetSection, state: ChapterSheetState, actions: ChapterSheetActions) {
    if (section != ChapterSheetSection.SORT || state.fromPlace) return
    FilledTonalIconButton(onClick = { actions.onDirection(!state.sortDescending) }, modifier = Modifier.size(32.dp)) {
        Icon(
            imageVector = sortDirectionIcon(state.sortDescending),
            contentDescription = stringResource(sortDirectionLabel(state.sortDescending)),
            modifier = Modifier.size(18.dp),
        )
    }
}

/** [section]'s heading, with [action] at its end, over [content]; no heading in a sheet of its own. */
@Composable
private fun Section(
    section: ChapterSheetSection,
    action: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Column(modifier = Modifier.padding(start = SheetInset, end = SheetInset, top = 16.dp, bottom = 4.dp)) {
        if (LocalSectionHeading.current) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(section.title),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                action?.invoke()
            }
        }
        content()
    }
}

/** Whether a section shows its heading: not in a sheet of its own, which is titled with it. */
private val LocalSectionHeading = staticCompositionLocalOf { true }

@Composable
private fun ChipRow(content: @Composable () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        content()
    }
}

/** Chips on one line. Where they don't fit (large text), they scroll sideways, the cut edge fading out. */
@Composable
internal fun ScrollingChipRow(
    modifier: Modifier = Modifier,
    contentPadding: Dp = 0.dp,
    content: @Composable () -> Unit,
) {
    val scroll = rememberScrollState()
    Row(
        modifier = modifier
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                val fade = FADE_WIDTH.toPx()
                if (scroll.value > 0) {
                    drawRect(
                        Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), startX = 0f, endX = fade),
                        blendMode = BlendMode.DstIn,
                    )
                }
                if (scroll.value < scroll.maxValue) {
                    drawRect(
                        Brush.horizontalGradient(
                            listOf(Color.Black, Color.Transparent),
                            startX = size.width - fade,
                            endX = size.width,
                        ),
                        blendMode = BlendMode.DstIn,
                    )
                }
            }
            .horizontalScroll(scroll)
            // TalkBack wants a chip at the foot or top of what scrolls brought further in first, and stops there for good
            .padding(horizontal = contentPadding, vertical = 1.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        content()
    }
}

private val FADE_WIDTH = 24.dp

@Composable
internal fun ShowChip(label: StringResource, state: TriState, onClick: (TriState) -> Unit, enabled: Boolean = true) {
    val description = stringResource(
        when (state) {
            TriState.DISABLED -> MR.strings.neiro_chapters_off
            TriState.ENABLED_IS -> MR.strings.neiro_chapters_only
            TriState.ENABLED_NOT -> MR.strings.neiro_chapters_hide
        },
    )
    SheetChip(
        label = stringResource(label),
        selected = state != TriState.DISABLED,
        role = Role.Button,
        modifier = Modifier.semantics { stateDescription = description },
        onClick = { onClick(state.next()) },
        enabled = enabled,
        struckThrough = state == TriState.ENABLED_NOT,
    )
}

@Composable
internal fun <T> Segmented(
    label: StringResource?,
    options: List<Pair<StringResource, T>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (label != null) {
        Text(
            text = stringResource(label),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 6.dp),
        )
    }
    val index = options.indexOfFirst { it.second == selected }
    if (lookSegments(options.map { stringResource(it.first) }, index, modifier) { onSelect(options[it].second) }) return
    SingleChoiceSegmentedButtonRow(modifier = modifier.fillMaxWidth()) {
        options.forEachIndexed { index, (text, value) ->
            SegmentedButton(
                selected = value == selected,
                onClick = { onSelect(value) },
                shape = SegmentedButtonDefaults.itemShape(index, options.size),
                label = { Text(text = stringResource(text)) },
            )
        }
    }
}

@Composable
private fun TitleRow(title: String, activeCount: Int, action: @Composable () -> Unit = {}) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = SheetInset)
            .heightIn(min = 40.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f),
        )
        if (activeCount > 0) {
            Text(
                text = stringResource(MR.strings.neiro_chapters_active, activeCount),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        action()
    }
}

@Composable
private fun Footer(onReset: () -> Unit, onUseForAll: () -> Unit) {
    Column {
        HorizontalDivider()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onReset, contentPadding = ButtonDefaults.TextButtonWithIconContentPadding) {
                Icon(
                    imageVector = MaterialSymbols.Rounded.RestartAlt,
                    contentDescription = null,
                    modifier = Modifier.size(ButtonDefaults.IconSize),
                )
                Spacer(modifier = Modifier.width(ButtonDefaults.IconSpacing))
                Text(text = stringResource(MR.strings.action_reset))
            }
            Spacer(modifier = Modifier.weight(1f))
            FilledTonalButton(onClick = onUseForAll) {
                Text(text = stringResource(MR.strings.neiro_chapters_use_for_all))
            }
        }
    }
}

/**
 * A filter chip, in 48 of height. With an [icon], shown while [selected] (always with [alwaysShowIcon]), the chip keeps
 * its width either way where it can. Takes a long press when [onLongClick] is given.
 */
@Composable
internal fun SheetChip(
    label: String,
    selected: Boolean,
    role: Role,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    alwaysShowIcon: Boolean = false,
    struckThrough: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
) = Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
    appLook.chip(
        LookChip(
            label = label,
            role = role,
            onClick = onClick,
            selected = selected,
            modifier = modifier,
            enabled = enabled,
            icon = icon.takeIf { selected || alwaysShowIcon },
            hasIconRoom = icon != null,
            struckThrough = struckThrough,
            onLongClick = onLongClick,
            onLongClickLabel = onLongClickLabel,
        ),
    )
}

/** Done, after Groups' Use defaults and Show all where they apply. */
@Composable
private fun SingleSectionFooter(
    section: ChapterSheetSection,
    state: ChapterSheetState,
    actions: ChapterSheetActions,
    onDone: () -> Unit,
) {
    HorizontalDivider()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Under each other where large text leaves no room beside Done
        FlowRow(modifier = Modifier.weight(1f)) {
            if (section == ChapterSheetSection.GROUPS && state.groupsOwnChoice) {
                TextButton(onClick = actions.onGroupsUseDefaults) {
                    Text(text = stringResource(MR.strings.neiro_uploads_use_defaults))
                }
                TextButton(onClick = actions.onGroupsAsDefault) {
                    Text(text = stringResource(MR.strings.set_chapter_settings_as_default))
                }
            }
        }
        FilledTonalButton(onClick = onDone) {
            Text(text = stringResource(MR.strings.neiro_done))
        }
    }
}

internal val SheetInset = 24.dp

/** The sections the full sheet shows while collapsed. */
private val CollapsedSections =
    setOf(ChapterSheetSection.GROUPS, ChapterSheetSection.SHOW, ChapterSheetSection.LANGUAGES)

/** Sections the full sheet sets apart with a divider. */
private val DividedSections = setOf(ChapterSheetSection.SORT, ChapterSheetSection.DISPLAY)

/** The name of Mihon's sort [sorting] mode; Source for one it doesn't know. */
internal fun sortModeLabel(sorting: Long): StringResource =
    SortModes.firstOrNull { it.second == sorting }?.first ?: MR.strings.neiro_chapters_source

internal fun sortDirectionIcon(descending: Boolean): ImageVector =
    if (descending) MaterialSymbols.Rounded.ArrowDownward else MaterialSymbols.Rounded.ArrowUpward

internal fun sortDirectionLabel(descending: Boolean): StringResource =
    if (descending) MR.strings.neiro_filters_sort_descending else MR.strings.neiro_filters_sort_ascending

private val SortModes = listOf(
    MR.strings.neiro_chapters_source to Manga.CHAPTER_SORTING_SOURCE,
    MR.strings.neiro_chapters_number to Manga.CHAPTER_SORTING_NUMBER,
    MR.strings.neiro_chapters_date to Manga.CHAPTER_SORTING_UPLOAD_DATE,
    MR.strings.neiro_chapters_name to Manga.CHAPTER_SORTING_ALPHABET,
)

private val DisplayModes = listOf(
    MR.strings.neiro_chapters_name to Manga.CHAPTER_DISPLAY_NAME,
    MR.strings.neiro_chapters_number to Manga.CHAPTER_DISPLAY_NUMBER,
)

private val LanguageDisplays = listOf(
    MR.strings.neiro_chapters_name to ChapterLanguageDisplay.NAME,
    MR.strings.neiro_chapters_code to ChapterLanguageDisplay.CODE,
    MR.strings.neiro_chapters_off to ChapterLanguageDisplay.HIDDEN,
)
