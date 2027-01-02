package neiro.chapters

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import mihon.core.metro.metroGraph
import neiro.gestures.Gesture
import neiro.home.HomeGraph
import neiro.look.Hold
import neiro.place.NearChapters
import tachiyomi.presentation.core.i18n.stringResource

/**
 * Holding the button that reads the series [mangaId] on: the chapters round your place, to start from another. The one
 * at your place is [onRead], the button itself.
 */
@Composable
internal fun rememberNearbyChapters(mangaId: Long, onRead: () -> Unit): Hold {
    var isOpen by remember(mangaId) { mutableStateOf(false) }
    val label = stringResource(Gesture.CONTINUE.does)
    if (isOpen) {
        val context = LocalContext.current
        val near by produceState<NearChapters?>(null, mangaId) {
            value = context.metroGraph<HomeGraph>().placeReader.near(mangaId)
        }
        near?.let { near ->
            ChapterPicker(
                chapters = near.chapters,
                selected = near.here,
                onDismiss = { isOpen = false },
                onPick = { chapter ->
                    isOpen = false
                    if (chapter.id == near.here) {
                        onRead()
                    } else {
                        context.startActivity(ReaderActivity.newIntent(context, chapter.mangaId, chapter.id))
                    }
                },
                title = label,
                hasSearch = false,
                reading = true,
            )
        }
    }
    return Hold(label) { isOpen = true }
}
