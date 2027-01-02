package neiro.network

import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import eu.kanade.tachiyomi.source.Source
import mihon.app.di.appGraph
import neiro.network.CloudflareChecks.of
import neiro.setup.ActionLine
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource

/** The Cloudflare checks of a search in several sources, for the rows of those it lists. */
class SearchChecks internal constructor(private val checks: PageChecks) {

    /** In [source]'s row while it loads: its check once that wants the user, else [loading]. */
    @Composable
    fun Row(source: Source, loading: @Composable () -> Unit) {
        val sites = remember(source) { listOfNotNull(CloudflareChecks.siteOf(source)) }
        val asked = checks.asked.of(sites).firstOrNull() ?: return loading()
        val queue = LocalContext.current.appGraph.cloudflareChallengeQueue
        CheckRow(onVerify = { queue.verify(listOf(asked.host)) })
    }
}

/** As the other words of a row: under the source's name. */
@Composable
internal fun CheckRow(onVerify: () -> Unit) = ActionLine(
    text = stringResource(MR.strings.cloudflare_challenge_title),
    action = stringResource(MR.strings.neiro_check_verify),
    onClick = onVerify,
    margin = MaterialTheme.padding.medium,
    style = LocalTextStyle.current,
)

/** [loading] are the sources with a row that waits for them, [searched] all of them. */
@Composable
fun searchChecks(loading: Set<Source>, searched: Set<Source>): SearchChecks {
    val shownSites = remember(loading) { loading.mapNotNullTo(mutableSetOf(), CloudflareChecks::siteOf) }
    val sites = remember(searched) { searched.mapNotNullTo(mutableSetOf(), CloudflareChecks::siteOf) }
    return SearchChecks(pageChecks(shownSites, sites))
}
