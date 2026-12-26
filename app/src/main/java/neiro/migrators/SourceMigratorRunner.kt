package neiro.migrators

import android.app.Application
import android.os.Bundle
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import eu.kanade.domain.manga.model.toSManga
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.source.SourceMigrator
import eu.kanade.tachiyomi.source.SourceMigrators
import eu.kanade.tachiyomi.source.model.SManga
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import logcat.LogPriority
import mihon.core.metro.metroGraph
import neiro.browse.BrowsePreferences
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.repository.MangaRepository
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlin.time.Duration.Companion.minutes

@ContributesTo(AppScope::class)
interface SourceMigratorGraph {
    val extensionManager: ExtensionManager
    val migratorStore: MigratorStore
    val libraryMerger: LibraryMerger
    val mangaRepository: MangaRepository
    val browsePreferences: BrowsePreferences
}

/**
 * Runs an extension's tachiyomix source migrators (its `tachiyomix.migratorClass` metadata) whenever Mihon's
 * `ExtensionLoader` loads it from its apk: at app start and after an install or update. Library entries go through
 * the migrators they haven't gone through yet, in ascending version; a migrator that throws ends the extension's run,
 * which the next load tries again.
 */
object SourceMigratorRunner {

    private const val METADATA_MIGRATOR_CLASS = "tachiyomix.migratorClass"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // One extension at a time: runs read and write the same library
    private val running = Mutex()

    private val graph by lazy { Injekt.get<Application>().metroGraph<SourceMigratorGraph>() }

    /** Called by `ExtensionLoader` for an extension it loaded from its apk; runs once Mihon registered it. */
    fun loaded(pkgName: String, versionCode: Long, metaData: Bundle, classLoader: ClassLoader) {
        val name = metaData.getString(METADATA_MIGRATOR_CLASS)?.trim()?.takeIf { it.isNotEmpty() } ?: return
        val className = if (name.startsWith(".")) pkgName + name else name
        scope.launch {
            val extension = withTimeoutOrNull(5.minutes) {
                graph.extensionManager.loadedExtensionsFlow
                    .mapNotNull { loaded -> loaded.find { it.pkgName == pkgName && it.versionCode == versionCode } }
                    .first()
            } ?: return@launch
            running.withLock { run(extension, className, classLoader) }
        }
    }

    private suspend fun run(extension: Extension.Loaded, className: String, classLoader: ClassLoader) {
        val pkgName = extension.pkgName
        try {
            val migrators = (
                Class.forName(className, false, classLoader).getDeclaredConstructor().newInstance()
                    as SourceMigrators
                )()
                .sortedBy { it.version }
            if (migrators.isEmpty()) return
            val ownIds = extension.sources.mapTo(HashSet()) { it.id }
            val otherIds = otherExtensionSources(pkgName)
            for (migrator in migrators) runMigrator(extension, migrator, ownIds, otherIds)
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            // LinkageError too: an extension built against API this app lacks
            logcat(LogPriority.WARN, e) { "Source migrators of $pkgName stopped" }
        }
    }

    /** Source ids of the other installed extensions, loaded or not (those as Browse last saw them loaded). */
    private suspend fun otherExtensionSources(pkgName: String): Set<Long> {
        val manager = graph.extensionManager
        val loaded = manager.getLoadedExtensions().filter { it.pkgName != pkgName }
        val notLoaded = manager.getNotLoadedExtensions().mapTo(HashSet()) { it.pkgName } - pkgName
        val remembered = graph.browsePreferences.extensionSources().first()
        return loaded.flatMapTo(HashSet()) { ext -> ext.sources.map { it.id } } +
            notLoaded.flatMap { remembered[it].orEmpty() }
    }

    private suspend fun runMigrator(
        extension: Extension.Loaded,
        migrator: SourceMigrator,
        ownIds: Set<Long>,
        otherIds: Set<Long>,
    ) {
        val version = migrator.version
        val target = extension.sources.find { it.id == migrator.sourceId }
        val sources = offeredSources(migrator.sourceId, migrator.fromSourceIds, ownIds, otherIds)
        if (target == null || sources == null) {
            logcat(LogPriority.WARN) { "Source migrator $version of ${extension.pkgName} targets a foreign source" }
            return
        }
        val store = graph.migratorStore
        val offered = entriesToOffer(
            entries = store.entries(),
            sources = sources,
            versions = store.versions(extension.pkgName),
            version = version,
        ).map { graph.mangaRepository.getMangaById(it.mangaId) }
        if (offered.isEmpty()) return

        val entries = offered.map { manga ->
            // Mihon's leaves the strategy out, which a migrator handing the entry back would reset
            SourceMigrator.Entry(manga.source, manga.toSManga().apply { update_strategy = manga.updateStrategy })
        }
        val results = migrator.migrate(entries)
        check(results.size == offered.size) { "Migrator $version returned ${results.size} of ${offered.size} entries" }
        val resolved = offered.zip(results) { manga, result -> manga.resolve(result) }
        val occupants = resolved.mapNotNull { it.targetUrl }.distinct().associateWith { url ->
            graph.mangaRepository.getMangaByUrlAndSourceId(url, target.id)?.id
        }
        val plan = planMigration(target.id, resolved, occupants::get)
        val details = offered.zip(results).mapNotNull { (manga, result) -> result?.let { manga.id to it } }.toMap()
        graph.libraryMerger.apply(plan, target, details)

        val keepers = plan.groups.map { it.keeperId }
        store.advance(extension.pkgName, offered.map { it.id } + keepers - plan.deferred, version)
        logcat {
            "Source migrator $version of ${extension.pkgName}: ${offered.size} offered, " +
                "${plan.groups.size} resolved, ${plan.deferred.size} deferred"
        }
    }

    private fun Manga.resolve(result: SManga?) = Resolved(id, source, url, result?.url?.takeIf { it.isNotEmpty() })
}
