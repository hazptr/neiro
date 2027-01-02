package neiro.setup

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.icerock.moko.resources.StringResource
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import neiro.browse.AddStoreDialog
import tachiyomi.i18n.MR

/**
 * What stands where a series would fail: [label] is how its source can be had, [get] does that; [running] while one is
 * got.
 */
@Immutable
internal class GetSource(val label: StringResource, val running: Boolean, val get: () -> Unit)

/**
 * Null where the chapter [chapterId] of the series [mangaId] can be read on: [source] is here, or the chapter is
 * downloaded. [onMigrate] is for one no store has. [says]: what came of it, where no line over the tabs does.
 */
@Composable
internal fun rememberGetSource(
    source: Long,
    mangaId: Long,
    chapterId: Long?,
    onMigrate: (() -> Unit)?,
    says: Boolean = false,
): GetSource? {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sources = missingSources()
    val way by remember(source, mangaId, chapterId) { sources.wayTo(source, mangaId, chapterId) }
        .collectAsStateWithLifecycle(null)
    val getting by sources.getting.collectAsStateWithLifecycle()
    var addsStore by remember { mutableStateOf(false) }
    if (addsStore) AddStoreDialog(onDismissRequest = { addsStore = false })
    val (label, act) = when (way) {
        null -> return null

        SourceWay.STORE -> MR.strings.neiro_browse_add_store to { addsStore = true }

        SourceWay.MIGRATE -> MR.strings.action_migrate to (onMigrate ?: return null)

        SourceWay.GET -> MR.strings.neiro_sources_get_one to {
            sources.get(listOf(source))
            if (says) {
                scope.launch {
                    sources.getting.first { !it.running }.failure(source)?.let { context.toast(it) }
                }
            }
        }
    }
    LaunchedEffect(Unit) { sources.goOn() }
    return GetSource(label, getting.running, act)
}

/** Why [source] didn't come, null when it did, or the user said no. */
private fun Getting.failure(source: Long): StringResource? = when {
    unreachable -> MR.strings.neiro_sources_unreachable
    refused -> MR.strings.neiro_sources_not_allowed
    source in failed -> MR.strings.neiro_not_downloaded
    else -> null
}
