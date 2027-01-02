package neiro.migration

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import neiro.downloads.DownloadFolderHost
import neiro.look.LookChangeHost
import neiro.match.MatchSheetHost
import neiro.oldmusic.OldMusicHost
import neiro.pill.ResultPill

/**
 * The pill over whatever screen is open with the progress of a migration's, a match's or a delete's file work and the
 * result it ends with, the Match sheet ([MatchSheetHost]), and the one recovery sweep after app start
 * ([DownloadFiles.sweepOnce]), the prompt for a download folder ([DownloadFolderHost]), a change of
 * look ([LookChangeHost]), and the conversion of old music ([OldMusicHost]). Composed by MainActivity.
 */
@Composable
fun MigrationHost() {
    val messages = remember { migrationGraph().pillMessages }
    ResultPill(messages)
    MatchSheetHost()
    DownloadFolderHost()
    LookChangeHost()
    OldMusicHost()
    LaunchedEffect(Unit) { migrationGraph().downloadFiles.sweepOnce() }
}
