package neiro.browse

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.data.backup.models.BackupPreference
import eu.kanade.tachiyomi.extension.ExtensionManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.getAndSet
import tachiyomi.domain.source.repository.SourceRepository

/**
 * The languages read: Mihon's enabled languages, which hold every code there is while All languages is on. That it is on
 * is that the ones chosen before it are stored, also when there were none.
 */
@Inject
@SingleIn(AppScope::class)
class BrowseLanguages(
    preferenceStore: PreferenceStore,
    sourcePreferences: SourcePreferences,
    private val sourceRepository: Lazy<SourceRepository>,
    private val extensionManager: Lazy<ExtensionManager>,
) {
    private val enabled: Preference<Set<String>> = sourcePreferences.enabledLanguages
    private val before = preferenceStore.getStringSet("pref_neiro_browse_languages_before_all", emptySet())

    /** Those [enabled], and those chosen [before] All languages, null while it's off. */
    data class Read(val enabled: Set<String>, val before: Set<String>?)

    fun changes(): Flow<Read> =
        combine(enabled.changes(), before.changes()) { _, _ -> read() }.distinctUntilChanged()

    @Synchronized
    private fun read() = Read(enabled.get(), if (before.isSet()) before.get() else null)

    /** All languages, which [keepAll] fills in, or exactly those from before it again. */
    @Synchronized
    fun setAll(isAll: Boolean) {
        if (isAll == before.isSet()) return
        if (isAll) {
            before.set(enabled.get())
        } else {
            val chosen = before.get()
            before.delete()
            enabled.set(chosen)
        }
    }

    /** Nothing while all are on: a tap on what the screen showed just before. */
    @Synchronized
    fun toggle(language: String) {
        if (!before.isSet()) enabled.getAndSet { if (language in it) it - language else it + language }
    }

    /** Runs with the app: while all are on, enables each language of the installed sources and the stores that isn't. */
    suspend fun keepAll() {
        before.changes().map { before.isSet() }.distinctUntilChanged().collectLatest { isAll ->
            if (!isAll) return@collectLatest
            combine(
                sourceRepository.value.getSources().map { all -> all.mapTo(HashSet()) { it.lang } }
                    .distinctUntilChanged(),
                extensionManager.value.availableExtensionsFlow.map { it.flatMapTo(HashSet()) { ext -> ext.languages } }
                    .distinctUntilChanged(),
                // A restored backup and Mihon's first run replace them
                enabled.changes(),
            ) { installed, stores, _ -> installed + stores }
                .collect(::enable)
        }
    }

    @Synchronized
    private fun enable(languages: Set<String>) {
        if (!before.isSet()) return
        val all = enabled.get() + languages
        if (all.size > enabled.get().size) enabled.set(all)
    }

    /** Before [backup]'s settings are restored: its languages are all of them only if it says so. */
    @Synchronized
    fun onRestore(backup: List<BackupPreference>) {
        val keys = backup.map { it.key }
        if (enabled.key() in keys && before.key() !in keys) before.delete()
    }
}
