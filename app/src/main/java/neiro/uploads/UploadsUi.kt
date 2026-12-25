package neiro.uploads

import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.components.relativeDateText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import neiro.downloads.ChapterIdentity
import neiro.look.Rail
import neiro.look.RailMark
import neiro.look.appLook
import neiro.preview.appLocale
import neiro.preview.languageName
import neiro.story.Word
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/** A chapter of [manga] with other uploads. */
@Immutable
data class SeriesUploads(val manga: Manga, val copies: ChapterCopies) {
    /** The upload shown and the others. */
    val all: List<Chapter> get() = copies.others + copies.shown
}

/**
 * The uploads of a chapter by group, date and whether they're downloaded, the shown one ticked. [onAutomatic] goes back
 * to the automatic choice, null when that is what shows. [message]: what failed, for which there is [onRetry].
 */
@Composable
fun UploadList(
    uploads: SeriesUploads,
    onPick: (Chapter) -> Unit,
    onAutomatic: (() -> Unit)?,
    message: String? = null,
    onRetry: () -> Unit = {},
) {
    val (shown, others) = uploads.copies
    val downloaded by produceState<Set<Long>?>(null, uploads) {
        value = withContext(Dispatchers.IO) { SeriesDownloads.of(uploads.manga).of(others + shown) }
    }
    val ids = downloaded ?: return
    val look = appLook
    Column(
        modifier = Modifier
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(vertical = 12.dp),
    ) {
        Text(
            text = shown.name,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = look.margin, vertical = 8.dp),
        )
        if (message != null) {
            Row(
                modifier = Modifier.padding(start = look.margin, end = look.margin - 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f).padding(vertical = 8.dp),
                )
                Word(stringResource(MR.strings.action_retry), onRetry)
            }
        }
        // With nothing to pick from there is only the error
        val uploads = if (others.isEmpty()) emptyList() else listOf(shown) + others.sortedByDescending { it.id in ids }
        uploads.forEachIndexed { index, upload ->
            UploadLine(
                upload = upload,
                isShown = index == 0,
                rail = Rail(above = true, below = index < uploads.lastIndex),
                facts = listOfNotNull(stringResource(MR.strings.label_downloaded).takeIf { upload.id in ids }),
                onClick = { if (index > 0) onPick(upload) },
            )
        }
        if (onAutomatic != null) {
            Text(
                text = stringResource(MR.strings.neiro_uploads_automatic),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button, onClick = onAutomatic)
                    .padding(start = look.uploadStart(), top = 16.dp, end = look.margin, bottom = 16.dp),
            )
        }
    }
}

/**
 * One [upload] of a chapter: its group over its language, its date and [facts], then [end]. [isShown]: the one listed.
 * [rail] ties it to the others.
 */
@Composable
internal fun UploadLine(
    upload: Chapter,
    isShown: Boolean,
    rail: Rail,
    facts: List<String>,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    end: @Composable () -> Unit = {},
) {
    val locale = appLocale()
    val small = listOfNotNull(
        ChapterIdentity.languageOf(upload, null)?.let { languageName(it, locale) },
        relativeDateText(upload.dateUpload).takeIf { upload.dateUpload != null },
    ) + facts + listOfNotNull(stringResource(MR.strings.preview_locked).takeIf { !upload.isReadable() })
    val look = appLook
    val mark = if (isShown) RailMark.PICKED else RailMark.BRANCH
    val modifier = Modifier
        .fillMaxWidth()
        .semantics { selected = isShown }
        .combinedClickable(
            role = Role.RadioButton,
            onLongClickLabel = stringResource(MR.strings.action_menu_overflow_description),
            onLongClick = onLongClick,
            onClick = onClick,
        )
    look.upload(isShown, rail.copy(mark = mark), look.margin + RAIL, modifier) {
        val name = upload.scanlator ?: stringResource(MR.strings.unknown)
        Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
            Text(
                text = name,
                style = look.fitted(MaterialTheme.typography.bodyLarge, name),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (small.isNotEmpty()) {
                Text(
                    text = small.joinToString(" · "),
                    modifier = Modifier.alpha(0.7f),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        end()
    }
}

/** Where the line down a list of chapters is, from the page's margin. */
internal val RAIL: Dp = 6.dp
