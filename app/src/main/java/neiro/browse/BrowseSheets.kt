package neiro.browse

import android.content.res.Resources
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import dev.icerock.moko.resources.StringResource
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.util.system.LocaleHelper
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.KeyboardArrowRight
import mihon.icons.materialsymbols.rounded.Check
import mihon.icons.materialsymbols.rounded.CloudOff
import mihon.icons.materialsymbols.rounded.DeleteSweep
import mihon.icons.materialsymbols.rounded.Error
import mihon.icons.materialsymbols.rounded.Search
import mihon.icons.materialsymbols.rounded.Security
import neiro.look.dotted
import neiro.look.grouped
import neiro.look.lookColors
import neiro.ui.TitledSheet
import neiro.ui.heightLock
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import java.util.Locale

/**
 * The disabled extensions, from the chip: why each is disabled and what it holds in the library; a tap opens its
 * sheet. At the end, uninstalling the ones with nothing in the library, after one confirmation.
 */
@Composable
internal fun DisabledSheet(
    state: BrowseHomeState,
    onOpen: (Extension.NotLoaded) -> Unit,
    onRemove: (List<Extension.NotLoaded>) -> Unit,
    onDismissRequest: () -> Unit,
) {
    val items = state.disabled
    val unused = remember(items) { removableUnused(items) }
    var confirm by rememberSaveable { mutableStateOf(false) }
    if (items.isEmpty()) {
        LaunchedEffect(Unit) { onDismissRequest() }
        return
    }
    TitledSheet(title = stringResource(MR.strings.disabled), onDismissRequest = onDismissRequest) {
        LazyColumn(modifier = Modifier.padding(top = 8.dp)) {
            items(items, key = { it.extension.pkgName }) { item ->
                DisabledRow(
                    item = item,
                    onClick = { onOpen(item.extension) },
                )
            }
            if (unused.isNotEmpty()) {
                item(key = "remove-unused") {
                    BrowseListRow(
                        title = AnnotatedString(
                            pluralStringResource(MR.plurals.neiro_browse_remove_unused, unused.size, unused.size),
                        ),
                        onClick = { confirm = true },
                        modifier = Modifier.padding(top = 8.dp, bottom = 16.dp),
                        icon = {
                            Icon(
                                imageVector = MaterialSymbols.Rounded.DeleteSweep,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        },
                        subtitle = { SubtitleText(stringResource(MR.strings.neiro_browse_nothing_in_library)) },
                    )
                }
            }
        }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = {
                Text(
                    text = pluralStringResource(
                        MR.plurals.neiro_browse_uninstall_all_confirm,
                        unused.size,
                        unused.size,
                    ),
                )
            },
            text = { Text(text = unused.joinToString { it.name }) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirm = false
                        onRemove(unused)
                    },
                ) {
                    Text(text = stringResource(MR.strings.ext_uninstall))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirm = false }) {
                    Text(text = stringResource(MR.strings.action_cancel))
                }
            },
        )
    }
}

internal val DisabledReason.label: StringResource
    get() = when (this) {
        DisabledReason.NotInStores -> MR.strings.neiro_browse_not_in_stores
        DisabledReason.OutsideStores -> MR.strings.neiro_browse_outside_stores
        DisabledReason.Broken -> MR.strings.neiro_browse_broken
    }

/** A disabled extension: its reason with an icon, and its series in the library. */
@Composable
private fun DisabledRow(item: DisabledItem, onClick: () -> Unit) {
    val (icon, color) = when (item.reason) {
        DisabledReason.NotInStores -> MaterialSymbols.Rounded.CloudOff to MaterialTheme.colorScheme.tertiary
        DisabledReason.OutsideStores -> MaterialSymbols.Rounded.Security to MaterialTheme.colorScheme.error
        DisabledReason.Broken -> MaterialSymbols.Rounded.Error to MaterialTheme.colorScheme.error
    }
    BrowseListRow(
        title = AnnotatedString(item.extension.name),
        onClick = onClick,
        icon = { InstalledIcon(item.extension) },
        subtitle = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(imageVector = icon, contentDescription = null, tint = color, modifier = Modifier.size(14.dp))
                SubtitleText(
                    listOfNotNull(
                        stringResource(item.reason.label),
                        item.inLibrary?.takeIf { it > 0 }?.let {
                            pluralStringResource(MR.plurals.neiro_browse_in_library, it, it)
                        },
                    ).dotted(),
                )
            }
        },
        trailing = {
            Icon(
                imageVector = MaterialSymbols.AutoMirroredRounded.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
    )
}

/**
 * All languages, then those to add to the chips, from the installed sources and the stores, without those in [shown]:
 * the device's languages first, then the most offered. A search field shows once the list is long. While all are on
 * there is only that row.
 */
@Composable
internal fun AddLanguageSheet(
    state: BrowseHomeState,
    shown: Set<String>,
    onAdd: (String) -> Unit,
    onAll: (Boolean) -> Unit,
    onDismissRequest: () -> Unit,
) {
    val rows = languageRows(state, shown)
    TitledSheet(
        title = stringResource(languageSheetTitle(state)),
        onDismissRequest = onDismissRequest,
        // Fully open, and while searching as tall as the space above the keyboard, so the field stays in view
        fullHeight = rows.size > SEARCH_LANGUAGES_FROM,
    ) {
        LanguageList(state, rows, onAdd, onAll)
    }
}

internal fun languageSheetTitle(state: BrowseHomeState): StringResource =
    if (state.isAllLanguages) MR.strings.neiro_chapters_languages else MR.strings.neiro_browse_add_language

/** A language in the sheet, by its own name and, where that's another, the one in the app's language. */
internal class LanguageRow(val option: LanguageOption, val native: String, val local: String?)

@Composable
internal fun languageRows(state: BrowseHomeState, shown: Set<String>): List<LanguageRow> {
    val uiLocale = LocalConfiguration.current.locales[0]
    val context = LocalContext.current
    return remember(state.offeredLanguages, state.isAllLanguages, shown, uiLocale) {
        if (state.isAllLanguages) return@remember emptyList()
        val system = Resources.getSystem().configuration.locales.let { list -> List(list.size()) { list[it].language } }
        addableLanguages(state.offeredLanguages, shown, system).map { option ->
            val native = LocaleHelper.getSourceDisplayName(option.code, context)
            val local = Locale.forLanguageTag(option.code).getDisplayName(uiLocale)
                .replaceFirstChar { it.uppercase(uiLocale) }
                .takeIf { option.code != MULTI && it.isNotEmpty() && !it.equals(native, ignoreCase = true) }
            LanguageRow(option, native, local)
        }
    }
}

@Composable
internal fun ColumnScope.LanguageList(
    state: BrowseHomeState,
    rows: List<LanguageRow>,
    onAdd: (String) -> Unit,
    onAll: (Boolean) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var focused by remember { mutableStateOf(false) }
    val searching = remember { derivedStateOf { focused || query.isNotEmpty() } }
    val shownRows = remember(rows, query) {
        rows.filter { matchesLanguage(query, it.native, it.local.orEmpty(), it.option.code) }
    }
    if (rows.size > SEARCH_LANGUAGES_FROM) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MaterialTheme.padding.medium, vertical = MaterialTheme.padding.small)
                .onFocusChanged { focused = it.isFocused },
            placeholder = { Text(text = stringResource(MR.strings.neiro_browse_find_language)) },
            leadingIcon = { Icon(imageVector = MaterialSymbols.Rounded.Search, contentDescription = null) },
            singleLine = true,
            shape = RoundedCornerShape(24.dp),
        )
    }
    val all = stringResource(MR.strings.neiro_browse_all_languages)
    LazyColumn(modifier = Modifier.weight(1f, fill = false).heightIn(max = 520.dp).heightLock(searching)) {
        if (matchesLanguage(query, all)) {
            item(key = "all-languages") {
                val isOn = state.isAllLanguages
                Row(
                    modifier = Modifier
                        .toggleable(isOn, role = Role.Checkbox, onValueChange = onAll)
                        .languageRow(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LanguageText(all, listOf(sourceCount(state.offeredLanguages.size)), Modifier.weight(1f))
                    if (isOn) {
                        Icon(
                            imageVector = MaterialSymbols.Rounded.Check,
                            contentDescription = null,
                            modifier = Modifier.size(24.dp),
                            tint = lookColors.accent,
                        )
                    }
                }
                if (shownRows.isNotEmpty()) HorizontalDivider(color = lookColors.rule)
            }
        }
        items(shownRows, key = { it.option.code }) { row ->
            LanguageText(
                name = row.native,
                facts = listOfNotNull(row.local, sourceCount(row.option.sources)),
                modifier = Modifier.clickable { onAdd(row.option.code) }.languageRow(),
            )
        }
    }
}

private fun Modifier.languageRow() = fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)

@Composable
private fun LanguageText(name: String, facts: List<String>, modifier: Modifier) = Column(modifier) {
    Text(text = name, style = MaterialTheme.typography.bodyLarge)
    SubtitleText(facts.dotted())
}

@Composable
private fun sourceCount(count: Int) =
    pluralStringResource(MR.plurals.neiro_browse_source_count, count, grouped(count))

private const val SEARCH_LANGUAGES_FROM = 12

/** Mihon's warning before trusting an extension, with its note for one its store no longer lists. */
@Composable
internal fun ExtensionTrustDialog(
    isObsolete: Boolean,
    onClickConfirm: () -> Unit,
    onDismissRequest: () -> Unit,
) {
    AlertDialog(
        title = { Text(text = stringResource(MR.strings.untrusted_extension)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (isObsolete) Text(text = stringResource(MR.strings.obsolete_untrusted_extension_message))
                Text(text = stringResource(MR.strings.untrusted_extension_message))
            }
        },
        confirmButton = {
            TextButton(onClick = onClickConfirm) { Text(text = stringResource(MR.strings.ext_trust)) }
        },
        dismissButton = {
            TextButton(onClick = onDismissRequest) { Text(text = stringResource(MR.strings.action_cancel)) }
        },
        onDismissRequest = onDismissRequest,
    )
}

/** The names behind "Updated N extensions". */
@Composable
internal fun UpdatedDialog(names: List<String>, onDismissRequest: () -> Unit) {
    AlertDialog(
        title = { Text(text = stringResource(MR.strings.neiro_browse_updated_title)) },
        text = { Text(text = names.sortedBy { it.lowercase() }.joinToString("\n")) },
        confirmButton = {
            TextButton(onClick = onDismissRequest) { Text(text = stringResource(MR.strings.action_ok)) }
        },
        onDismissRequest = onDismissRequest,
    )
}
