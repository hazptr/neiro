package neiro.network

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.source.Source
import mihon.app.di.appGraph
import neiro.look.lookColors
import neiro.network.CloudflareChecks.of
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource

/** The Cloudflare checks of a search in several sources, for the rows of those it lists. */
class SearchChecks internal constructor(private val checks: PageChecks) {

    /** In [source]'s row while it loads: its check if there is one, else [loading]. */
    @Composable
    fun Row(source: Source, loading: @Composable () -> Unit) {
        val sites = remember(source) { listOfNotNull(CloudflareChecks.siteOf(source)) }
        val asked = checks.asked.of(sites).firstOrNull()
        if (asked == null && checks.running.of(sites).isEmpty()) {
            loading()
            return
        }
        val queue = LocalContext.current.appGraph.cloudflareChallengeQueue
        Column(Modifier.padding(horizontal = MaterialTheme.padding.medium, vertical = MaterialTheme.padding.small)) {
            Text(
                text = stringResource(
                    if (asked != null) MR.strings.neiro_check_asks else MR.strings.neiro_check_running,
                ),
                color = lookColors.mid,
                style = MaterialTheme.typography.bodyMedium,
            )
            if (asked != null) {
                TextButton(onClick = { queue.verify(asked) }, modifier = Modifier.offset(x = (-12).dp)) {
                    Text(stringResource(MR.strings.neiro_check_verify))
                }
            }
        }
    }
}

/** [loading] are the sources with a row that waits for them, [searched] all of them. */
@Composable
fun searchChecks(loading: Set<Source>, searched: Set<Source>): SearchChecks {
    val shownSites = remember(loading) { loading.mapNotNullTo(mutableSetOf(), CloudflareChecks::siteOf) }
    val sites = remember(searched) { searched.mapNotNullTo(mutableSetOf(), CloudflareChecks::siteOf) }
    return SearchChecks(pageChecks(shownSites, sites))
}
