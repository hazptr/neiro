package eu.kanade.tachiyomi.ui.download

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.animateFloatingActionButton
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metrox.viewmodel.metroViewModel
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.AppBarActions
import eu.kanade.presentation.components.DropdownMenu
import eu.kanade.presentation.components.DropdownMenuItem
import eu.kanade.presentation.components.NestedMenuItem
import eu.kanade.presentation.download.DownloadQueueList
import mihon.core.navigation.LocalNavigator
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.Sort
import mihon.icons.materialsymbols.rounded.ArrowDownward
import mihon.icons.materialsymbols.rounded.ArrowUpward
import mihon.icons.materialsymbols.rounded.CalendarMonth
import mihon.icons.materialsymbols.rounded.Close
import mihon.icons.materialsymbols.rounded.FormatListNumbered
import mihon.icons.materialsymbols.roundedfilled.Pause
import mihon.icons.materialsymbols.roundedfilled.PlayArrow
import neiro.look.SmallExtendedFloatingActionButton
import neiro.look.lookTitle
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.Pill
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen

@Composable
fun DownloadQueueScreen(viewModel: DownloadQueueViewModel = metroViewModel()) {
    val navigator = LocalNavigator.current
    val downloadList by viewModel.state.collectAsStateWithLifecycle()
    val downloadCount by remember {
        derivedStateOf { downloadList.sumOf { it.downloads.size } }
    }

    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior(rememberTopAppBarState())
    var fabExpanded by remember { mutableStateOf(true) }
    val nestedScrollConnection = remember {
        // All this lines just for fab state :/
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                fabExpanded = available.y >= 0
                return scrollBehavior.nestedScrollConnection.onPreScroll(available, source)
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                return scrollBehavior.nestedScrollConnection.onPostScroll(consumed, available, source)
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                return scrollBehavior.nestedScrollConnection.onPreFling(available)
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                return scrollBehavior.nestedScrollConnection.onPostFling(consumed, available)
            }
        }
    }

    Scaffold(
        topBar = neiro.downloads.withQueueLine(downloadList, scrollBehavior.state) {
            AppBar(
                titleContent = titleContent@{
                    val title = stringResource(MR.strings.label_download_queue)
                    if (lookTitle(title, downloadCount.takeIf { it > 0 }?.toString(), Modifier)) return@titleContent
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = stringResource(MR.strings.label_download_queue),
                            maxLines = 1,
                            modifier = Modifier.weight(1f, false),
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (downloadCount > 0) {
                            val pillAlpha = if (isSystemInDarkTheme()) 0.12f else 0.08f
                            Pill(
                                text = "$downloadCount",
                                modifier = Modifier.padding(start = 4.dp),
                                color = MaterialTheme.colorScheme.onBackground
                                    .copy(alpha = pillAlpha),
                                fontSize = 14.sp,
                            )
                        }
                    }
                },
                navigateUp = neiro.home.upUnlessTab(navigator::pop),
                actions = {
                    if (!downloadList.isBlank) {
                        var sortExpanded by remember { mutableStateOf(false) }
                        val onDismissRequest = { sortExpanded = false }
                        DropdownMenu(
                            expanded = sortExpanded,
                            onDismissRequest = onDismissRequest,
                        ) {
                            NestedMenuItem(
                                text = { Text(text = stringResource(MR.strings.action_order_by_upload_date)) },
                                icon = MaterialSymbols.Rounded.CalendarMonth,
                                children = { closeMenu ->
                                    DropdownMenuItem(
                                        text = { Text(text = stringResource(MR.strings.action_newest)) },
                                        icon = MaterialSymbols.Rounded.ArrowDownward,
                                        onClick = {
                                            viewModel.reorderQueue(
                                                compareBy { it.chapter.dateUpload },
                                                true,
                                            )
                                            closeMenu()
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(text = stringResource(MR.strings.action_oldest)) },
                                        icon = MaterialSymbols.Rounded.ArrowUpward,
                                        onClick = {
                                            viewModel.reorderQueue(
                                                compareBy { it.chapter.dateUpload },
                                                false,
                                            )
                                            closeMenu()
                                        },
                                    )
                                },
                            )
                            NestedMenuItem(
                                text = { Text(text = stringResource(MR.strings.action_order_by_chapter_number)) },
                                icon = MaterialSymbols.Rounded.FormatListNumbered,
                                children = { closeMenu ->
                                    DropdownMenuItem(
                                        text = { Text(text = stringResource(MR.strings.action_asc)) },
                                        icon = MaterialSymbols.Rounded.ArrowUpward,
                                        onClick = {
                                            viewModel.reorderQueue(
                                                compareBy(Chapter.naturalSort) { it.chapter },
                                                false,
                                            )
                                            closeMenu()
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(text = stringResource(MR.strings.action_desc)) },
                                        icon = MaterialSymbols.Rounded.ArrowDownward,
                                        onClick = {
                                            viewModel.reorderQueue(
                                                compareBy(Chapter.naturalSort) { it.chapter },
                                                true,
                                            )
                                            closeMenu()
                                        },
                                    )
                                },
                            )
                        }

                        AppBarActions(
                            listOfNotNull(
                                AppBar.Action(
                                    title = stringResource(MR.strings.action_sort),
                                    icon = MaterialSymbols.AutoMirroredRounded.Sort,
                                    onClick = { sortExpanded = true },
                                ).takeIf { downloadList.isNotEmpty() },
                                AppBar.OverflowAction(
                                    title = stringResource(MR.strings.action_cancel_all),
                                    icon = MaterialSymbols.Rounded.Close,
                                    onClick = { viewModel.clearQueue() },
                                ),
                                neiro.explorer.manageDownloads(navigator),
                            ),
                        )
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
        floatingActionButton = {
            val isRunning = downloadList.goesOn
            SmallExtendedFloatingActionButton(
                text = {
                    val id = if (isRunning) {
                        MR.strings.action_pause
                    } else {
                        MR.strings.action_resume
                    }
                    Text(text = stringResource(id))
                },
                icon = {
                    val icon = if (isRunning) {
                        MaterialSymbols.RoundedFilled.Pause
                    } else {
                        MaterialSymbols.RoundedFilled.PlayArrow
                    }
                    Icon(imageVector = icon, contentDescription = null)
                },
                onClick = {
                    if (isRunning) {
                        viewModel.pauseDownloads()
                    } else {
                        viewModel.startDownloads()
                    }
                },
                expanded = fabExpanded,
                modifier = Modifier.animateFloatingActionButton(
                    visible = downloadList.isNotEmpty(),
                    alignment = Alignment.BottomEnd,
                ),
            )
        },
    ) { contentPadding ->
        if (downloadList.status == null) return@Scaffold
        if (downloadList.isBlank) {
            EmptyScreen(
                stringRes = MR.strings.information_no_downloads,
                modifier = Modifier.padding(contentPadding),
                actions = listOf(neiro.explorer.manageDownloadsWhenEmpty(navigator)),
            )
            return@Scaffold
        }

        val lazyListState = neiro.look.rememberBarList()
        val failed = neiro.downloads.rememberFailedChapters(
            page = downloadList,
            list = lazyListState,
            onRetry = viewModel::retry,
            onRemove = viewModel::cancel,
        )
        DownloadQueueList(
            sections = downloadList.sections,
            lazyListState = lazyListState,
            contentPadding = contentPadding,
            onReorder = viewModel::reorder,
            onMove = viewModel::move,
            onMoveSeries = viewModel::moveSeries,
            onCancel = { viewModel.cancel(listOf(it)) },
            onCancelSeries = viewModel::cancelSeries,
            modifier = Modifier.nestedScroll(nestedScrollConnection).then(failed.modifier()),
            isRunning = downloadList.isRunning,
            failed = failed,
        )
    }
}
