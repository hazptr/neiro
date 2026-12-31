package neiro.history

import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import eu.kanade.presentation.util.formatChapterNumber
import eu.kanade.tachiyomi.util.lang.toTimestampString
import kotlinx.datetime.TimeZoneContext
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Delete
import mihon.icons.materialsymbols.rounded.Favorite
import neiro.look.CoverRow
import neiro.look.LookIcon
import neiro.look.dotted
import neiro.look.lookColors
import neiro.look.lookIcon
import neiro.look.title
import tachiyomi.domain.history.model.HistoryWithRelations
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import java.time.format.DateTimeFormatter

/** What was read, by its cover, in every look the size it has in Updates. Always true: Mihon's row isn't used. */
@Composable
fun historyRow(
    history: HistoryWithRelations,
    timeFormatter: DateTimeFormatter,
    onClickCover: () -> Unit,
    onClickResume: () -> Unit,
    onClickDelete: () -> Unit,
    onClickFavorite: () -> Unit,
    modifier: Modifier,
): Boolean {
    val colors = lookColors
    val pick = rememberPick(history.mangaId)
    val toggle = pick?.toggle
    CoverRow(
        cover = history.coverData,
        title = history.title,
        onClick = toggle ?: onClickResume,
        modifier = modifier,
        selected = pick?.isPicked == true,
        onLongClick = pick?.hold,
        onClickCover = onClickCover.takeIf { toggle == null },
        end = {
            if (toggle != null) return@CoverRow
            if (!history.coverData.isMangaFavorite) {
                IconButton(onClick = onClickFavorite) {
                    Icon(
                        lookIcon(LookIcon.FAVOURITE, MaterialSymbols.Rounded.Favorite),
                        contentDescription = stringResource(MR.strings.add_to_library),
                        tint = colors.ink,
                    )
                }
            }
            IconButton(onClick = onClickDelete) {
                Icon(
                    MaterialSymbols.Rounded.Delete,
                    contentDescription = stringResource(MR.strings.action_delete),
                    tint = colors.mid,
                )
            }
        },
    ) {
        val readAt = remember(timeFormatter, history.readAt) {
            history.readAt?.toTimestampString(timeFormatter, TimeZoneContext.System.currentTimeZone())?.takeIf {
                it.isNotEmpty()
            }
        }
        val chapter = if (history.chapterNumber > -1) {
            stringResource(MR.strings.display_mode_chapter, formatChapterNumber(history.chapterNumber))
        } else {
            null
        }
        Text(
            text = listOfNotNull(chapter, readAt).dotted(),
            style = MaterialTheme.typography.bodySmall,
            color = colors.mid,
        )
    }
    return true
}
