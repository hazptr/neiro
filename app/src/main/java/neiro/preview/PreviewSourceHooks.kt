package neiro.preview

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.domain.manga.interactor.SetMangaViewerFlags
import eu.kanade.domain.manga.model.toSManga
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import eu.kanade.tachiyomi.ui.reader.setting.ReadingMode
import kotlinx.coroutines.CancellationException
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.model.Manga

/**
 * What Neiro does with the preview members around a source update, called from Mihon's `UpdateMangaFromRemote`:
 * applies the source's self-migrations before the update, and stores the update's series and chapter facts and
 * related titles after it.
 */
@Inject
@SingleIn(AppScope::class)
class PreviewSourceHooks(
    private val store: PreviewMetaStore,
    private val setMangaViewerFlags: SetMangaViewerFlags,
) {

    /**
     * Applies the source's migrations newer than the ones already applied to [manga], in version order, if it is in
     * the library. Returns the series as it is now (with its new URL when one moved it).
     *
     * A migration that leaves the entry unresolved still counts as applied: the lib says such entries may be offered
     * again by a later version. One that throws stops here and is retried on the next update.
     */
    suspend fun migrate(source: Source, manga: Manga): Manga {
        if (!manga.favorite) return manga
        val migrations = try {
            source.getMigrations()
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            // LinkageError too: an extension built against types this app lacks
            return manga
        }
        if (migrations.isEmpty()) return manga
        var applied = store.migrationVersion(manga.id)
        var current = manga
        for (migration in migrations.sortedBy { it.version }) {
            if (migration.version <= applied) continue
            try {
                val sManga = current.toSManga()
                val replacement = migration.migrate(listOf(sManga))
                    .firstOrNull { it.first == current.url }?.second
                val url = replacement?.url
                if (url != null && url.isNotEmpty() && url != current.url) {
                    if (store.moveMangaUrl(current.id, current.source, url)) {
                        logcat { "Source migration ${migration.version} moved ${current.title} to $url" }
                        current = current.copy(url = url)
                    }
                }
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                logcat(LogPriority.WARN, e) { "Source migration ${migration.version} failed for ${current.title}" }
                break
            }
            applied = migration.version
            store.setMigrationVersion(current.id, applied)
        }
        return current
    }

    private suspend fun applyReadingMode(manga: Manga, readingMode: String?) {
        val mode = READING_MODES[readingMode] ?: return
        if (manga.viewerFlags.toInt() and ReadingMode.MASK != ReadingMode.DEFAULT.flagValue) return
        setMangaViewerFlags.awaitSetReadingMode(manga.id, mode.flagValue.toLong())
    }

    /**
     * Stores what [update] carries: series facts when details were fetched, chapter facts when chapters were. The
     * first time the source names a reading mode for [manga], it becomes the series' reader mode unless the user
     * already picked one.
     */
    suspend fun onUpdate(manga: Manga, update: SMangaUpdate, fetchDetails: Boolean, fetchChapters: Boolean) {
        val mangaId = manga.id
        try {
            if (fetchDetails) {
                val meta = MangaMeta.of(update.manga).takeUnless { it.isEmpty }
                val known = store.mangaMeta(mangaId)?.readingModeName
                store.saveManga(mangaId, meta)
                if (known == null) applyReadingMode(manga, meta?.readingModeName)
            }
            if (fetchChapters) {
                store.replaceChapters(mangaId, update.chapters.associate { it.url to ChapterMeta.of(it) })
            }
            update.related?.let { PreviewRelated.put(mangaId, it) }
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            // Facts are extras: losing them must not fail the update
            logcat(LogPriority.WARN, e) { "Couldn't store preview metadata" }
        }
    }
}

private val READING_MODES = mapOf(
    "RightToLeft" to ReadingMode.RIGHT_TO_LEFT,
    "LeftToRight" to ReadingMode.LEFT_TO_RIGHT,
    "LongStrip" to ReadingMode.WEBTOON,
)

/** The related titles the source's last update handed over, per series, for the related titles screen. */
object PreviewRelated {

    private const val SIZE = 32

    private val entries = object : LinkedHashMap<Long, suspend () -> List<SManga>>(SIZE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, suspend () -> List<SManga>>?) =
            size > SIZE
    }

    @Synchronized
    fun put(mangaId: Long, related: suspend () -> List<SManga>) {
        entries[mangaId] = related
    }

    @Synchronized
    fun get(mangaId: Long): (suspend () -> List<SManga>)? = entries[mangaId]
}
