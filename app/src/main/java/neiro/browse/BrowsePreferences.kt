package neiro.browse

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.presentation.more.settings.Preference.PreferenceItem
import eu.kanade.tachiyomi.extension.model.Extension
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import mihon.core.metro.metroGraph
import mihon.domain.extension.model.ExtensionStore
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.getAndSet
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/**
 * What Browse remembers beyond Mihon's source settings: the order sources were pinned in (Mihon keeps pins as a set),
 * each extension's source ids (app state, not backed up), the stores Get sources leaves out and its 18+ chip, and
 * whether title search follows the typing.
 */
@Inject
@SingleIn(AppScope::class)
class BrowsePreferences(preferenceStore: PreferenceStore) {

    private val pinOrder = preferenceStore.getString(Preference.appStateKey("neiro_browse_pin_order"), "")

    // pkgName:sourceId of the extensions seen loaded, so a disabled one can still count its library series
    private val extensionSources =
        preferenceStore.getStringSet(Preference.appStateKey("neiro_browse_extension_sources"), emptySet())

    /** Index URLs of the stores whose extensions Browse doesn't offer. */
    val hiddenStores: Preference<Set<String>> =
        preferenceStore.getStringSet("pref_neiro_hidden_extension_stores", emptySet())

    /** Whether the search box searches titles once typing pauses; off, only the search key or a tap does. */
    val liveTitleSearch: Preference<Boolean> = preferenceStore.getBoolean("pref_neiro_browse_live_title_search", true)

    /** Whether a tap on a series in a source's list opens its preview ([neiro.look]) instead of its page. */
    val tapPreviews: Preference<Boolean> = preferenceStore.getBoolean("pref_neiro_browse_tap_previews", true)

    /** Whether Get sources lists 18+ extensions; off until the user turns its chip on. */
    val showAdultOffers: Preference<Boolean> = preferenceStore.getBoolean("pref_neiro_browse_show_adult_offers", false)

    /** The pinned source ids in the order they were pinned. */
    fun pinOrder(): Flow<List<Long>> = pinOrder.changes().map { it.toIds() }

    fun setPinned(id: Long, pinned: Boolean) {
        pinOrder.getAndSet { stored ->
            val ids = stored.toIds().filter { it != id }
            (if (pinned) ids + id else ids).joinToString(",")
        }
    }

    /** The source ids of each extension that was ever seen loaded, by package. */
    fun extensionSources(): Flow<Map<String, Set<Long>>> = extensionSources.changes().map { stored ->
        stored.groupBy({ it.substringBeforeLast(':') }, { it.substringAfterLast(':').toLong() })
            .mapValues { it.value.toSet() }
    }

    /** Records the source ids of [loaded], replacing what was known of those packages. */
    fun rememberSources(loaded: List<Extension.Loaded>) {
        val packages = loaded.mapTo(HashSet()) { it.pkgName }
        val seen = loaded.flatMap { ext -> ext.sources.map { "${ext.pkgName}:${it.id}" } }
        extensionSources.getAndSet { stored ->
            stored.filterNotTo(HashSet()) { it.substringBeforeLast(':') in packages } +
                seen
        }
    }

    fun toggleStore(store: ExtensionStore) {
        hiddenStores.getAndSet { hidden ->
            if (store.indexUrl in hidden) hidden - store.indexUrl else hidden + store.indexUrl
        }
    }

    private fun String.toIds() = split(',').mapNotNull { it.trim().toLongOrNull() }
}

@ContributesTo(AppScope::class)
interface BrowseGraph {
    val browsePreferences: BrowsePreferences
}

/** The Neiro settings row for [BrowsePreferences.liveTitleSearch]. */
@Composable
fun liveTitleSearchPreference(): PreferenceItem.SwitchPreference {
    val context = LocalContext.current
    val preferences = remember { context.metroGraph<BrowseGraph>().browsePreferences }
    return PreferenceItem.SwitchPreference(
        preference = preferences.liveTitleSearch,
        title = stringResource(MR.strings.neiro_browse_live_title_search),
    )
}

/** The Neiro settings row for [BrowsePreferences.tapPreviews]. */
@Composable
fun tapPreviewsPreference(): PreferenceItem.ListPreference<Boolean> {
    val context = LocalContext.current
    val preferences = remember { context.metroGraph<BrowseGraph>().browsePreferences }
    return PreferenceItem.ListPreference(
        preference = preferences.tapPreviews,
        entries = mapOf(
            true to stringResource(MR.strings.neiro_quick_chips_preview),
            false to stringResource(MR.strings.neiro_live_series_page),
        ),
        title = stringResource(MR.strings.neiro_live_tap),
    )
}
