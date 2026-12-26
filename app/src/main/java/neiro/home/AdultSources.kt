package neiro.home

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.extension.model.Extension
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onEach
import mihon.domain.extension.model.ContentWarning
import neiro.data.db.NeiroDb
import tachiyomi.core.common.preference.PreferenceStore

/**
 * The sources of extensions marked 18+, by id. Loading the extensions takes a while at startup, so the last known ones
 * are kept and Home can go by them at once. They are in backups: a restored library is there before its extensions, and
 * nothing else says what its sources are. A source stays known when its extension is removed or not loaded, since its
 * series are still in the library.
 */
@Inject
@SingleIn(AppScope::class)
class AdultSources(
    private val extensionManager: ExtensionManager,
    private val db: NeiroDb,
    preferenceStore: PreferenceStore,
) {

    private val known = preferenceStore.getStringSet("pref_neiro_home_adult_sources", emptySet())

    /** The known ones first, then as the extensions load and change. The first run waits for the extensions. */
    val ids: Flow<Set<Long>> = flow {
        if (known.isSet()) emit(parse(known.get()))
        emitAll(
            combine(
                extensionManager.loadedExtensionsFlow,
                extensionManager.availableExtensionsFlow,
                // A restore brings others
                known.changes(),
            ) { loaded, available, ids -> update(parse(ids), loaded, available) }
                .distinctUntilChanged()
                .onEach { ids ->
                    // A store lists thousands; only those of the user's series matter
                    val used = db.query("SELECT DISTINCT source_id FROM manga") { getLong(0)!! }.toSet()
                    known.set(ids.filter { it in used }.mapTo(HashSet()) { it.toString() })
                },
        )
    }.distinctUntilChanged()

    private fun parse(ids: Set<String>): Set<Long> = ids.mapNotNullTo(HashSet(), String::toLongOrNull)

    companion object {
        /** [known] with what the [loaded] extensions say of their sources, and the stores of the others. */
        fun update(
            known: Set<Long>,
            loaded: Collection<Extension.Loaded>,
            available: Collection<Extension.Available>,
        ): Set<Long> {
            val warnings = available.flatMap { extension ->
                extension.sources.map { it.id to extension.contentWarning }
            }
                .plus(loaded.flatMap { extension -> extension.sources.map { it.id to extension.contentWarning } })
                .toMap()
            return known.filterTo(HashSet()) { it !in warnings } +
                warnings.filterValues { it == ContentWarning.NSFW }.keys
        }
    }
}
