package neiro.browse

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.source.ConfigurableSource
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.ui.browse.extension.details.ExtensionDetailsScreen
import eu.kanade.tachiyomi.ui.browse.extension.details.SourcePreferencesScreen
import eu.kanade.tachiyomi.ui.browse.migration.manga.MigrateMangaScreen
import eu.kanade.tachiyomi.ui.webview.WebViewScreen
import eu.kanade.tachiyomi.util.system.isPackageInstalled
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Block
import mihon.icons.materialsymbols.rounded.Delete
import mihon.icons.materialsymbols.rounded.Keep
import mihon.icons.materialsymbols.rounded.Public
import mihon.icons.materialsymbols.rounded.Settings
import mihon.icons.materialsymbols.rounded.SwapCalls
import mihon.icons.materialsymbols.roundedfilled.Keep
import mihon.icons.materialsymbols.roundedfilled.Visibility
import mihon.icons.materialsymbols.roundedfilled.VisibilityOff
import tachiyomi.domain.source.model.Source
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.source.local.isLocal

/**
 * A source's sheet, from a long press: where it comes from, its languages, Pin, Settings, WebView, Hide, Migrate and
 * Uninstall. A disabled extension's sheet leads with why, and Migrate and Trust.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SourceSheet(
    target: SheetTarget,
    state: BrowseHomeState,
    viewModel: BrowseHomeViewModel,
    actions: BrowseActions,
    onDismissRequest: () -> Unit,
) {
    val context = LocalContext.current
    val navigator = LocalNavigator.currentOrThrow
    val model = remember(target, state) { state.sheetModel(target) }
    if (model == null) {
        // Uninstalled meanwhile
        LaunchedEffect(Unit) { onDismissRequest() }
        return
    }
    val entry = model.entry
    val first = model.first
    val allSources = entry?.sources.orEmpty()
    val extension = model.extension
    val disabled = model.disabled
    val inLibrary = model.inLibrary
    val name = model.name

    val key = SheetTarget.save(target)
    var confirmUninstall by rememberSaveable(key) { mutableStateOf(false) }
    var confirmTrust by rememberSaveable(key) { mutableStateOf(false) }

    val migrate = {
        onDismissRequest()
        navigator.push(model.libraryIds.singleOrNull()?.let { MigrateMangaScreen(it) } ?: MigrateSourcesScreen())
    }
    val uninstall = {
        if (extension != null) {
            // Asks when the library may hold its series, or when it's a private copy Android won't confirm
            if (inLibrary != 0 || !context.isPackageInstalled(extension.pkgName)) {
                confirmUninstall = true
            } else {
                viewModel.uninstall(extension)
                onDismissRequest()
            }
        }
    }

    ModalBottomSheet(onDismissRequest = onDismissRequest) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding(),
        ) {
            SheetHeader(
                name = name,
                source = first,
                extension = extension,
                state = state,
                isMulti = entry is SourceEntry.Multi,
            )

            if (disabled != null) {
                DisabledBanner(disabled)
                Row(
                    modifier = Modifier.padding(horizontal = MaterialTheme.padding.medium),
                    horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
                ) {
                    // Its series may be in the library even when the count isn't known
                    if (inLibrary != 0) {
                        Button(onClick = migrate, modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (inLibrary == null) {
                                    stringResource(MR.strings.neiro_browse_migrate_series)
                                } else {
                                    pluralStringResource(MR.plurals.neiro_browse_migrate_n, inLibrary, inLibrary)
                                },
                            )
                        }
                    }
                    if (disabled != DisabledReason.Broken) {
                        OutlinedButton(
                            onClick = { confirmTrust = true },
                            modifier = if (inLibrary != 0) Modifier else Modifier.weight(1f),
                        ) {
                            Text(text = stringResource(MR.strings.ext_trust))
                        }
                    }
                }
            } else if (state.needsUpdate(extension)) {
                FilledTonalButton(
                    onClick = { actions.update(extension!!) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = MaterialTheme.padding.medium),
                ) {
                    Text(text = stringResource(MR.strings.ext_update))
                }
            }

            if (entry is SourceEntry.Multi && allSources.size > 1) {
                SheetLanguages(
                    sources = allSources,
                    enabled = state.enabledLanguages,
                    onOpen = { source ->
                        onDismissRequest()
                        actions.openSource(source)
                    },
                )
            }

            val pinned = first != null && state.pinned.any { it.id == first.id }
            val hidden = allSources.isNotEmpty() && allSources.all { it.id in state.hiddenSources }
            val runtime = (extension as? Extension.Loaded)?.sources?.find { it.id == first?.id }
            val isLocal = first?.isLocal() == true
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = MaterialTheme.padding.small, vertical = MaterialTheme.padding.medium),
                horizontalArrangement = Arrangement.SpaceAround,
            ) {
                SheetAction(
                    icon = if (pinned) MaterialSymbols.RoundedFilled.Keep else MaterialSymbols.Rounded.Keep,
                    label = stringResource(if (pinned) MR.strings.action_unpin else MR.strings.action_pin),
                    enabled = first != null,
                    onClick = { first?.let(viewModel::togglePin) },
                )
                if (!isLocal) {
                    SheetAction(
                        icon = MaterialSymbols.Rounded.Settings,
                        label = stringResource(MR.strings.action_settings),
                        enabled = extension is Extension.Loaded,
                        onClick = {
                            val ext = extension as? Extension.Loaded ?: return@SheetAction
                            onDismissRequest()
                            navigator.push(
                                if (ext.sources.size == 1 && runtime is ConfigurableSource) {
                                    SourcePreferencesScreen(runtime.id)
                                } else {
                                    ExtensionDetailsScreen(ext.pkgName)
                                },
                            )
                        },
                    )
                    SheetAction(
                        icon = MaterialSymbols.Rounded.Public,
                        label = stringResource(MR.strings.action_web_view),
                        enabled = runtime is HttpSource,
                        onClick = {
                            val source = runtime as? HttpSource ?: return@SheetAction
                            onDismissRequest()
                            navigator.push(
                                WebViewScreen(url = source.baseUrl, initialTitle = source.name, sourceId = source.id),
                            )
                        },
                    )
                }
                SheetAction(
                    icon = if (hidden) {
                        MaterialSymbols.RoundedFilled.Visibility
                    } else {
                        MaterialSymbols.RoundedFilled.VisibilityOff
                    },
                    label = stringResource(
                        if (hidden) MR.strings.neiro_browse_unhide else MR.strings.neiro_browse_hide,
                    ),
                    enabled = allSources.isNotEmpty(),
                    onClick = { viewModel.toggleHidden(allSources) },
                )
            }

            if (disabled == null && inLibrary != null && inLibrary > 0) {
                SheetRow(
                    icon = MaterialSymbols.Rounded.SwapCalls,
                    text = stringResource(MR.strings.neiro_browse_migrate_series),
                    note = pluralStringResource(MR.plurals.neiro_browse_in_library, inLibrary, inLibrary),
                    onClick = migrate,
                )
            }
            if (extension != null) {
                SheetRow(
                    icon = MaterialSymbols.Rounded.Delete,
                    text = stringResource(MR.strings.ext_uninstall),
                    onClick = uninstall,
                )
            }
            Spacer(Modifier.size(MaterialTheme.padding.medium))
        }
    }

    if (confirmUninstall && extension != null) {
        val dismiss = { confirmUninstall = false }
        AlertDialog(
            onDismissRequest = dismiss,
            title = { Text(text = stringResource(MR.strings.neiro_browse_uninstall_title, extension.name)) },
            text = if (inLibrary != null && inLibrary > 0) {
                { Text(text = pluralStringResource(MR.plurals.neiro_browse_in_library, inLibrary, inLibrary)) }
            } else {
                null
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        dismiss()
                        viewModel.uninstall(extension)
                        onDismissRequest()
                    },
                ) {
                    Text(
                        text = stringResource(
                            if (inLibrary != 0) MR.strings.neiro_browse_uninstall_anyway else MR.strings.ext_uninstall,
                        ),
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        dismiss()
                        if (inLibrary != 0) migrate()
                    },
                ) {
                    Text(
                        text = stringResource(
                            if (inLibrary != 0) MR.strings.neiro_browse_migrate_first else MR.strings.action_cancel,
                        ),
                    )
                }
            },
        )
    }

    if (confirmTrust) {
        val ext = extension as? Extension.NotLoaded
        ExtensionTrustDialog(
            isObsolete = (ext?.reason as? Extension.NotLoaded.Reason.Untrusted)?.isObsolete == true,
            onClickConfirm = {
                confirmTrust = false
                ext?.let(viewModel::trust)
            },
            onDismissRequest = { confirmTrust = false },
        )
    }
}

@Composable
private fun SheetHeader(
    name: String,
    source: Source?,
    extension: Extension.Installed?,
    state: BrowseHomeState,
    isMulti: Boolean,
) {
    Row(
        modifier = Modifier.padding(horizontal = MaterialTheme.padding.medium, vertical = MaterialTheme.padding.small),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
    ) {
        Surface(shape = RoundedCornerShape(16.dp), modifier = Modifier.size(56.dp)) {
            when {
                source != null -> SourceRowIcon(
                    source = source,
                    extension = extension,
                    step = state.step(extension?.pkgName),
                    showUpdate = false,
                    size = 56.dp,
                )
                extension != null -> InstalledIcon(extension, size = 56.dp)
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = name,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val version = extension?.versionName?.takeIf { it.isNotEmpty() }
            val reason = extension?.disabledReason()
            when {
                source?.isLocal() == true -> SubtitleText(stringResource(MR.strings.neiro_browse_local_summary))
                extension?.store != null && reason == null -> StoreLine(extension, listOfNotNull(version))
                else -> {
                    val language = when {
                        isMulti -> MULTI
                        source != null -> source.lang
                        // A disabled extension has no sources loaded; its store listing still names the language
                        else -> extension?.lang?.takeIf { it.isNotEmpty() }
                            ?: state.available.firstOrNull { it.pkgName == extension?.pkgName }?.lang
                    }
                    SubtitleText(
                        listOfNotNull(
                            language?.takeIf { it.isNotEmpty() }?.let { languageName(it) },
                            version,
                            // A disabled one's banner says why
                            if (extension is Extension.Loaded && reason != null) reason.label() else null,
                        ).joinToString(" · "),
                    )
                }
            }
        }
    }
}

@Composable
private fun DisabledBanner(reason: DisabledReason) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MaterialTheme.padding.medium, vertical = MaterialTheme.padding.small),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
    ) {
        Row(
            modifier = Modifier.padding(MaterialTheme.padding.medium),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
        ) {
            Icon(imageVector = MaterialSymbols.Rounded.Block, contentDescription = null)
            Column {
                Text(
                    text = stringResource(MR.strings.disabled),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = stringResource(
                        when (reason) {
                            DisabledReason.NotInStores -> MR.strings.neiro_browse_not_in_stores_banner
                            DisabledReason.OutsideStores -> MR.strings.neiro_browse_outside_stores
                            DisabledReason.Broken -> MR.strings.neiro_browse_broken
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

/** The extension's languages as chips, the enabled ones selected; a tap opens that language's source. */
@Composable
private fun SheetLanguages(sources: List<Source>, enabled: Set<String>, onOpen: (Source) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val languages = sources.map { it.lang }.distinct()
    val shown = if (expanded) languages else languages.take(SHEET_LANGUAGES)
    FlowRow(
        modifier = Modifier.padding(horizontal = MaterialTheme.padding.medium, vertical = MaterialTheme.padding.small),
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        shown.forEach { language ->
            BrowseChip(
                text = languageName(language),
                selected = language in enabled,
                onClick = { onOpen(sources.first { it.lang == language }) },
            )
        }
        if (!expanded && languages.size > SHEET_LANGUAGES) {
            BrowseChip(text = "+${languages.size - SHEET_LANGUAGES}", onClick = { expanded = true })
        }
    }
}

private const val SHEET_LANGUAGES = 4

@Composable
private fun SheetAction(icon: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    val color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline
    Column(
        modifier = Modifier
            .width(80.dp)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = MaterialTheme.padding.small),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = color)
        Text(text = label, style = MaterialTheme.typography.labelMedium, color = color, maxLines = 1)
    }
}

@Composable
private fun SheetRow(icon: ImageVector, text: String, onClick: () -> Unit, note: String? = null) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text = text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        if (note != null) {
            Text(
                text = note,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun DisabledReason.label(): String = stringResource(
    when (this) {
        DisabledReason.NotInStores -> MR.strings.neiro_browse_not_in_stores
        DisabledReason.OutsideStores -> MR.strings.neiro_browse_outside_stores
        DisabledReason.Broken -> MR.strings.neiro_browse_broken
    },
)
