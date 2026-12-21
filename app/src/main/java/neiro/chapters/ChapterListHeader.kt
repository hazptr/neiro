package neiro.chapters

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.ui.manga.MangaViewModel
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.FormatListBulleted
import mihon.icons.materialsymbols.rounded.FileDownloadOff
import mihon.icons.materialsymbols.roundedfilled.Warning
import neiro.downloads.rememberHiddenDownloads
import neiro.match.UnmatchedChips
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.pluralStringResource

/** One number on the chapter count line. */
internal enum class ChapterCountKind { CHAPTERS, MISSING, HIDDEN_DOWNLOADS }

internal data class ChapterCount(val kind: ChapterCountKind, val count: Int)

/** The count line's numbers: the chapters always, then missing chapters and hidden downloads when there are any. */
internal fun chapterCounts(chapters: Int, missing: Int, hiddenDownloads: Int): List<ChapterCount> = listOfNotNull(
    ChapterCount(ChapterCountKind.CHAPTERS, chapters),
    ChapterCount(ChapterCountKind.MISSING, missing).takeIf { missing > 0 },
    ChapterCount(ChapterCountKind.HIDDEN_DOWNLOADS, hiddenDownloads).takeIf { hiddenDownloads > 0 },
)

/**
 * The top of [state]'s chapter list, in place of Mihon's chapter header: the quick chips ([chips]), the count line
 * under them ([chapterCount] chapters, missing ones, downloads the filters hide; [onClick] opens the chapter sheet),
 * then the unmatched downloads' chips. [enabled]: not while selecting.
 */
@Composable
fun ChapterListHeader(
    state: MangaViewModel.State.Success,
    chapterCount: Int,
    chips: @Composable () -> Unit,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val counts = chapterCounts(
        chapters = chapterCount,
        missing = state.missingChapterCount,
        hiddenDownloads = rememberHiddenDownloads(state),
    )
    Column {
        // The chips' own touch padding is the gap above the count line; without chips the line keeps it itself
        Layout(contents = listOf(chips, { CountLine(counts, enabled, onClick) })) { (chipRow, line), constraints ->
            val loose = constraints.copy(minHeight = 0)
            val chipPlaceables = chipRow.map { it.measure(loose) }
            val chipHeight = chipPlaceables.maxOfOrNull { it.height } ?: 0
            val gap = if (chipHeight == 0) NO_CHIPS_GAP.roundToPx() else 0
            val linePlaceable = line.single().measure(loose)
            layout(constraints.maxWidth, chipHeight + gap + linePlaceable.height) {
                chipPlaceables.forEach { it.placeRelative(0, 0) }
                linePlaceable.placeRelative(0, chipHeight + gap)
            }
        }
        UnmatchedChips(state, enabled)
    }
}

/** `≡ 190 chapters  ⚠ 2 missing  3 downloads hidden`, each with its icon, wrapping only when it must. */
@Composable
private fun CountLine(counts: List<ChapterCount>, enabled: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        counts.forEach { (kind, count) ->
            val (icon, text) = when (kind) {
                ChapterCountKind.CHAPTERS ->
                    MaterialSymbols.AutoMirroredRounded.FormatListBulleted to
                        pluralStringResource(MR.plurals.manga_num_chapters, count, count)
                ChapterCountKind.MISSING ->
                    MaterialSymbols.RoundedFilled.Warning to
                        pluralStringResource(MR.plurals.neiro_chapters_missing, count, count)
                ChapterCountKind.HIDDEN_DOWNLOADS ->
                    MaterialSymbols.Rounded.FileDownloadOff to
                        pluralStringResource(MR.plurals.neiro_downloads_hidden, count, count)
            }
            val color = if (kind == ChapterCountKind.MISSING) colors.error else colors.onSurfaceVariant
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(18.dp))
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = color,
                    maxLines = 1,
                    modifier = Modifier.padding(start = 6.dp),
                )
            }
        }
    }
}

private val NO_CHIPS_GAP = 8.dp
