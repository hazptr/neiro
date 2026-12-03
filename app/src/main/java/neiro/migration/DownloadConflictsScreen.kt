package neiro.migration

import android.app.Application
import android.content.Context
import android.graphics.BitmapFactory
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.Navigator
import cafe.adriel.voyager.navigator.currentOrThrow
import com.hippo.unifile.UniFile
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.AppBarActions
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.ui.browse.migration.search.MigrateSearchScreen
import eu.kanade.tachiyomi.ui.browse.migration.search.MigrateSourceSearchScreen
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import eu.kanade.tachiyomi.util.lang.compareToCaseInsensitiveNaturalOrder
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import logcat.LogPriority
import mihon.core.archive.archiveReader
import mihon.core.metro.metroGraph
import mihon.feature.migration.config.MigrationConfigScreen
import mihon.feature.migration.list.MigrationListScreen
import tachiyomi.core.common.storage.extension
import tachiyomi.core.common.util.system.ImageUtil
import tachiyomi.core.common.util.system.logcat
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.InputStream

private fun graph() = Injekt.get<Application>().metroGraph<NeiroMigrationGraph>()

/**
 * Downloads that clashed with a file already in Local source during a migration, each with both copies side by
 * side: first pages, page count, size, date, and the reader for a closer look. [localDir] limits it to one Local
 * entry's folder.
 */
class DownloadConflictsScreen(private val localDir: String? = null) : Screen() {

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val store = remember { graph().downloadConflictStore }
        val mover = remember { graph().moveDownloadsToLocal }
        val all by store.conflicts.collectAsStateWithLifecycle()
        val conflicts = remember(all) { all.filter { localDir == null || it.localDir == localDir } }
        var busy by remember { mutableStateOf(emptySet<DownloadConflict>()) }
        // Bumped after a failed resolve, so the cards read both files again
        var refresh by remember { mutableStateOf(0) }

        LaunchedEffect(Unit) { store.announced() }

        fun resolve(targets: List<DownloadConflict>, choice: ConflictChoice) {
            busy = busy + targets
            scope.launch {
                val failed = targets.count { !mover.resolve(it, choice) }
                busy = busy - targets.toSet()
                if (failed > 0) {
                    refresh++
                    context.toast(MR.strings.neiro_download_conflict_failed)
                }
            }
        }

        Scaffold(
            topBar = { scrollBehavior ->
                AppBar(
                    title = stringResource(MR.strings.neiro_download_conflicts),
                    navigateUp = navigator::pop,
                    scrollBehavior = scrollBehavior,
                    actions = {
                        // Only while nothing is being settled, so a choice for all never races a single one
                        if (conflicts.size > 1 && busy.isEmpty()) {
                            AppBarActions(
                                listOf(
                                    AppBar.OverflowAction(
                                        title = stringResource(MR.strings.neiro_download_conflict_keep_local_all),
                                        onClick = { resolve(conflicts, ConflictChoice.KEEP_LOCAL) },
                                    ),
                                    AppBar.OverflowAction(
                                        title = stringResource(MR.strings.neiro_download_conflict_keep_new_all),
                                        onClick = { resolve(conflicts, ConflictChoice.KEEP_NEW) },
                                    ),
                                    AppBar.OverflowAction(
                                        title = stringResource(MR.strings.neiro_download_conflict_keep_both_all),
                                        onClick = { resolve(conflicts, ConflictChoice.KEEP_BOTH) },
                                    ),
                                ),
                            )
                        }
                    },
                )
            },
        ) { paddingValues ->
            if (conflicts.isEmpty()) {
                EmptyScreen(MR.strings.neiro_download_conflicts_none, modifier = Modifier.padding(paddingValues))
                return@Scaffold
            }
            LazyColumn(contentPadding = paddingValues) {
                item {
                    Text(
                        text = stringResource(MR.strings.neiro_download_conflicts_explainer),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(MaterialTheme.padding.medium),
                    )
                }
                items(conflicts, key = { it.encode() }) { conflict ->
                    ConflictCard(
                        conflict = conflict,
                        mover = mover,
                        busy = conflict in busy,
                        refresh = refresh,
                        onResolve = { resolve(listOf(conflict), it) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ConflictCard(
    conflict: DownloadConflict,
    mover: MoveDownloadsToLocal,
    busy: Boolean,
    refresh: Int,
    onResolve: (ConflictChoice) -> Unit,
) {
    val context = LocalContext.current
    val sides by produceState<ConflictSides?>(null, conflict, refresh) { value = mover.inspect(conflict) }

    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MaterialTheme.padding.medium, vertical = MaterialTheme.padding.small),
    ) {
        Column(modifier = Modifier.padding(MaterialTheme.padding.medium)) {
            Text(
                text = sides?.chapterName ?: conflict.fileName,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = sides?.title ?: conflict.oldTitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                modifier = Modifier.padding(top = MaterialTheme.padding.small),
                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
            ) {
                ConflictSide(
                    label = stringResource(MR.strings.neiro_download_conflict_in_local),
                    side = sides?.local,
                    loading = sides == null,
                    onOpen = { context.openInReader(it) },
                    modifier = Modifier.weight(1f),
                )
                ConflictSide(
                    label = stringResource(MR.strings.neiro_download_conflict_from, sides?.oldSourceName.orEmpty()),
                    side = sides?.incoming,
                    loading = sides == null,
                    onOpen = { context.openInReader(it) },
                    modifier = Modifier.weight(1f),
                )
            }
            if (busy) {
                Box(Modifier.fillMaxWidth().padding(top = MaterialTheme.padding.small), Alignment.Center) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp))
                }
            } else {
                Row(
                    modifier = Modifier.padding(top = MaterialTheme.padding.small),
                    horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
                ) {
                    listOf(
                        ConflictChoice.KEEP_LOCAL to MR.strings.neiro_download_conflict_keep_local,
                        ConflictChoice.KEEP_NEW to MR.strings.neiro_download_conflict_keep_new,
                        ConflictChoice.KEEP_BOTH to MR.strings.neiro_download_conflict_keep_both,
                    ).forEach { (choice, label) ->
                        OutlinedButton(
                            onClick = { onResolve(choice) },
                            contentPadding = PaddingValues(horizontal = 4.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(stringResource(label), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConflictSide(
    label: String,
    side: ConflictFile?,
    loading: Boolean,
    onOpen: (ConflictFile) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val preview by produceState<ChapterPreview?>(null, side) {
        value = side?.let { withContext(Dispatchers.IO) { ChapterPreview.load(context, it.file) } }
    }
    Column(modifier = modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            modifier = Modifier.padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            repeat(ChapterPreview.THUMBS) { index ->
                val thumb = preview?.thumbs?.getOrNull(index)
                val thumbModifier = Modifier
                    .weight(1f)
                    .aspectRatio(0.7f)
                    .clip(RoundedCornerShape(4.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                if (thumb != null) {
                    Image(
                        bitmap = thumb,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = thumbModifier,
                    )
                } else {
                    Box(thumbModifier)
                }
            }
        }
        val loaded = preview
        val lines = when {
            loading || (side != null && loaded == null) -> listOf("…")
            side == null || loaded == null -> listOf(stringResource(MR.strings.neiro_download_conflict_missing))
            else -> listOf(
                stringResource(MR.strings.neiro_download_conflict_pages, loaded.pages) + " · " +
                    Formatter.formatShortFileSize(context, loaded.size),
                DateUtils.formatDateTime(
                    context,
                    loaded.modified,
                    DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_ALL,
                ),
            )
        }
        lines.forEach { line ->
            Text(
                text = line,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (side?.chapterId != null) {
            TextButton(onClick = { onOpen(side) }) {
                Text(stringResource(MR.strings.neiro_download_conflict_open))
            }
        }
    }
}

private fun Context.openInReader(side: ConflictFile) {
    val mangaId = side.mangaId ?: return
    val chapterId = side.chapterId ?: return
    startActivity(ReaderActivity.newIntent(this, mangaId, chapterId))
}

/** What a chapter file holds: its pages counted the way the reader orders them, and the first few, small. */
private class ChapterPreview(val pages: Int, val size: Long, val modified: Long, val thumbs: List<ImageBitmap>) {
    companion object {
        const val THUMBS = 3
        private const val THUMB_HEIGHT = 240

        fun load(context: Context, file: UniFile): ChapterPreview? = try {
            if (file.isDirectory) {
                val images = file.listFiles().orEmpty()
                    .filter { it.isFile && ImageUtil.isImage(it.name) }
                    .sortedWith { a, b -> a.name.orEmpty().compareToCaseInsensitiveNaturalOrder(b.name.orEmpty()) }
                ChapterPreview(
                    pages = images.size,
                    size = images.sumOf { it.length() },
                    modified = file.lastModified(),
                    thumbs = images.take(THUMBS).mapNotNull { image -> image.openInputStream().use(::decode) },
                )
            } else if (file.extension.equals("cbz", ignoreCase = true)) {
                file.archiveReader(context).use { reader ->
                    val names = reader.useEntries { entries ->
                        entries.filter { it.isFile && ImageUtil.isImage(it.name) }.map { it.name }.toList()
                    }.sortedWith { a, b -> a.compareToCaseInsensitiveNaturalOrder(b) }
                    ChapterPreview(
                        pages = names.size,
                        size = file.length(),
                        modified = file.lastModified(),
                        thumbs = names.take(THUMBS).mapNotNull { name -> reader.getInputStream(name)?.use(::decode) },
                    )
                }
            } else {
                null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Couldn't preview ${file.name}" }
            null
        }

        private fun decode(stream: InputStream): ImageBitmap? {
            val bytes = stream.readBytes()
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outHeight <= 0) return null
            var sample = 1
            while (bounds.outHeight / (sample * 2) >= THUMB_HEIGHT) sample *= 2
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap()
        }
    }
}

/** How long the top screen must stay put before the conflict screen opens over it. */
private const val SETTLE_MILLIS = 700L

/**
 * Opens the conflict screen once after a migration leaves conflicts, when the user is back out of the migration
 * screens and has stayed on one screen for a moment (so the migration's own navigation doesn't close it). Also shows
 * a migration's pending download review ([DownloadReviewRequests]), and starts the one recovery sweep after app start
 * ([DownloadFiles.sweepOnce]).
 */
@Composable
fun DownloadConflictsHost(navigator: Navigator) {
    DownloadReviewHost()
    LaunchedEffect(Unit) { graph().downloadFiles.sweepOnce() }
    val store = remember { graph().downloadConflictStore }
    val announce by store.announce.collectAsStateWithLifecycle()
    val top = navigator.lastItem
    LaunchedEffect(announce, top) {
        if (!announce) return@LaunchedEffect
        if (top is DownloadConflictsScreen) {
            // Already showing them, new ones included
            store.announced()
            return@LaunchedEffect
        }
        if (top is MigrationListScreen || top is MigrationConfigScreen) return@LaunchedEffect
        if (top is MigrateSearchScreen || top is MigrateSourceSearchScreen) return@LaunchedEffect
        delay(SETTLE_MILLIS)
        if (store.conflicts.value.isNotEmpty()) navigator.push(DownloadConflictsScreen())
        store.announced()
    }
}

/** The series screen's menu entry, on a Local entry that has unresolved conflicts. */
@Composable
internal fun downloadConflictsAction(navigator: Navigator, sourceId: Long, url: String): AppBar.OverflowAction? {
    val store = remember { graph().downloadConflictStore }
    val conflicts by store.conflicts.collectAsStateWithLifecycle()
    if (sourceId != tachiyomi.source.local.LocalSource.ID) return null
    val count = conflicts.count { it.localDir == url }
    if (count == 0) return null
    return AppBar.OverflowAction(
        title = stringResource(MR.strings.neiro_action_download_conflicts, count),
        onClick = { navigator.push(DownloadConflictsScreen(url)) },
    )
}
