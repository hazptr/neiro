package neiro.uploads

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SmallExtendedFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import dev.zacsweers.metro.Inject
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.more.settings.Preference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import logcat.LogPriority
import mihon.core.metro.metroGraph
import mihon.core.navigation.LocalNavigator
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Add
import mihon.icons.materialsymbols.rounded.Close
import mihon.icons.materialsymbols.rounded.DragHandle
import neiro.data.db.NeiroDb
import neiro.library.HiddenSeries
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import tachiyomi.core.common.util.system.logcat
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.components.material.TextButton
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.components.material.topSmallPaddingValues
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.util.collectAsState
import tachiyomi.presentation.core.util.plus
import tachiyomi.presentation.core.util.shouldExpandFAB

/** The global rows: chapter uploads mode, preferred groups, blocked groups. */
@Composable
fun chapterUploadsPreferenceItems(): Array<Preference.PreferenceItem<out Any, out Any>> {
    val context = LocalContext.current
    val navigator = LocalNavigator.current
    val preferences = remember { context.metroGraph<ChapterUploadsGraph>().chapterUploadsPreferences }
    val preferred by preferences.preferredGroups.collectAsState()
    val blocked by preferences.blockedGroups.collectAsState()
    return arrayOf(
        Preference.PreferenceItem.ListPreference(
            preference = preferences.mode,
            entries = mapOf(
                ChapterUploads.Mode.ALL_UPLOADS to stringResource(MR.strings.neiro_uploads_mode_all),
                ChapterUploads.Mode.ONE_PER_CHAPTER to stringResource(MR.strings.neiro_uploads_mode_one),
            ),
            title = stringResource(MR.strings.neiro_uploads_mode),
        ),
        Preference.PreferenceItem.TextPreference(
            title = stringResource(MR.strings.neiro_uploads_preferred),
            subtitle = preferred.joinToString().ifEmpty { null },
            onClick = { navigator.push(GroupListRoute(GroupList.PREFERRED)) },
        ),
        Preference.PreferenceItem.TextPreference(
            title = stringResource(MR.strings.neiro_uploads_blocked),
            subtitle = blocked.sortedWith(String.CASE_INSENSITIVE_ORDER).joinToString().ifEmpty { null },
            onClick = { navigator.push(GroupListRoute(GroupList.BLOCKED)) },
        ),
    )
}

enum class GroupList { PREFERRED, BLOCKED }

/** The global preferred or blocked groups, from Neiro's settings. */
@Serializable
data class GroupListRoute(val list: GroupList) : NavKey

/** One of the global group lists: add (typed or from the library's groups), remove, and drag the preferred ones. */
@Composable
fun GroupListScreen(list: GroupList) {
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val graph = remember { context.metroGraph<ChapterUploadsGraph>() }
    val preferences = graph.chapterUploadsPreferences
    val ordered = list == GroupList.PREFERRED
    val preferred by preferences.preferredGroups.collectAsState()
    val blocked by preferences.blockedGroups.collectAsState()
    // Blocked groups are a set, shown by name
    val stored = if (ordered) preferred else remember(blocked) { blocked.sortedWith(String.CASE_INSENSITIVE_ORDER) }
    fun save(groups: List<String>) {
        val distinct = ChapterUploads.distinctGroups(groups)
        if (ordered) preferences.preferredGroups.set(distinct) else preferences.blockedGroups.set(distinct.toSet())
    }

    var adding by rememberSaveable { mutableStateOf(false) }
    if (adding) {
        AddGroupsDialog(
            present = stored,
            libraryGroups = graph.libraryGroups,
            onDismissRequest = { adding = false },
            onAdd = { save(stored + it) },
        )
    }

    val listState = rememberLazyListState()
    Scaffold(
        topBar = { scrollBehavior ->
            AppBar(
                title = stringResource(
                    if (ordered) MR.strings.neiro_uploads_preferred else MR.strings.neiro_uploads_blocked,
                ),
                navigateUp = navigator::pop,
                scrollBehavior = scrollBehavior,
            )
        },
        floatingActionButton = {
            SmallExtendedFloatingActionButton(
                text = { Text(text = stringResource(MR.strings.action_add)) },
                icon = { Icon(imageVector = MaterialSymbols.Rounded.Add, contentDescription = null) },
                onClick = { adding = true },
                expanded = listState.shouldExpandFAB(),
            )
        },
    ) { paddingValues ->
        if (stored.isEmpty()) {
            EmptyScreen(stringRes = MR.strings.neiro_uploads_no_groups, modifier = Modifier.padding(paddingValues))
            return@Scaffold
        }
        val rows = remember { stored.toMutableStateList() }
        val reorderState = rememberReorderableLazyListState(listState, paddingValues) { from, to ->
            rows.add(to.index, rows.removeAt(from.index))
        }
        LaunchedEffect(stored) {
            if (!reorderState.isAnyItemDragging && rows.toList() != stored) {
                rows.clear()
                rows.addAll(stored)
            }
        }
        // Saved once a drag ends, so the list doesn't reload under the finger
        LaunchedEffect(reorderState.isAnyItemDragging) {
            if (!reorderState.isAnyItemDragging && rows.toList() != stored) save(rows.toList())
        }
        val moveUp = stringResource(MR.strings.neiro_move_up)
        val moveDown = stringResource(MR.strings.neiro_move_down)
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = listState,
            contentPadding = paddingValues +
                topSmallPaddingValues +
                PaddingValues(horizontal = MaterialTheme.padding.medium),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
        ) {
            itemsIndexed(rows, key = { _, group -> group }) { index, group ->
                ReorderableItem(reorderState, key = group, enabled = ordered) {
                    val move = { by: Int ->
                        rows.add(index + by, rows.removeAt(index))
                        save(rows.toList())
                    }
                    ElevatedCard(
                        modifier = Modifier
                            .animateItem()
                            .semantics {
                                if (!ordered) return@semantics
                                customActions = listOfNotNull(
                                    CustomAccessibilityAction(moveUp) {
                                        move(-1)
                                        true
                                    }
                                        .takeIf { index > 0 },
                                    CustomAccessibilityAction(moveDown) {
                                        move(1)
                                        true
                                    }
                                        .takeIf { index < rows.lastIndex },
                                )
                            },
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .padding(start = if (ordered) 0.dp else MaterialTheme.padding.medium),
                        ) {
                            if (ordered) {
                                Icon(
                                    imageVector = MaterialSymbols.Rounded.DragHandle,
                                    contentDescription = null,
                                    modifier = Modifier
                                        .padding(MaterialTheme.padding.medium)
                                        .draggableHandle(),
                                )
                            }
                            Text(text = group, modifier = Modifier.weight(1f))
                            IconButton(onClick = { save(rows.filterNot { it == group }) }) {
                                Icon(
                                    imageVector = MaterialSymbols.Rounded.Close,
                                    contentDescription = stringResource(MR.strings.action_remove),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A name to type, and the library's groups not in [present] to select, matching what's typed. */
@Composable
private fun AddGroupsDialog(
    present: List<String>,
    libraryGroups: LibraryGroups,
    onDismissRequest: () -> Unit,
    onAdd: (List<String>) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    val selected = remember { mutableListOf<String>().toMutableStateList() }
    var known by remember { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(Unit) {
        val presentNames = present.mapTo(HashSet(), ChapterUploads::normalized)
        known = try {
            libraryGroups.all().filterNot { ChapterUploads.normalized(it) in presentNames }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            logcat(LogPriority.ERROR, e) { "Couldn't read the library's groups" }
            emptyList()
        }
    }
    val shown = remember(known, name) { known.filter { it.contains(name.trim(), ignoreCase = true) } }
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(text = stringResource(MR.strings.neiro_uploads_add_group)) },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                LazyColumn(modifier = Modifier.padding(top = MaterialTheme.padding.small)) {
                    items(shown, key = { it }) { group ->
                        val isSelected = group in selected
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { if (!selected.remove(group)) selected.add(group) },
                        ) {
                            Checkbox(checked = isSelected, onCheckedChange = null)
                            Text(
                                text = group,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(start = MaterialTheme.padding.small),
                            )
                        }
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismissRequest) {
                Text(text = stringResource(MR.strings.action_cancel))
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() || selected.isNotEmpty(),
                onClick = {
                    onAdd(listOfNotNull(name.trim().ifEmpty { null }) + selected)
                    onDismissRequest()
                },
            ) {
                Text(text = stringResource(MR.strings.action_add))
            }
        },
    )
}

/** Every group credited on a chapter of a library title, but those only locked views' titles credit. */
@Inject
class LibraryGroups(private val db: NeiroDb) {

    suspend fun all(): List<String> = withContext(Dispatchers.IO) {
        val shown = HiddenSeries.awaitVisible(
            db.query(
                """
                SELECT DISTINCT C.manga_id, S.value
                FROM chapter C, json_each(C.remote_scanlators) S
                WHERE C.manga_id IN (SELECT id FROM manga WHERE user_favorite_at IS NOT NULL)
                """.trimIndent(),
            ) { getLong(0)!! to getString(1) },
        ) { it.first }
        val groups = shown.mapNotNull { it.second }.distinct()
        ChapterUploads.distinctGroups(groups).sortedWith(String.CASE_INSENSITIVE_ORDER)
    }
}
