package neiro.preview

import dev.zacsweers.metro.Inject
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat

/**
 * The preview facts in a backup: one JSON string per series (Neiro's own field of `BackupManga`), with the chapter
 * facts keyed by chapter URL like Mihon's own backup of chapters.
 */
@Inject
class PreviewBackup(private val store: PreviewMetaStore) {

    @Serializable
    private data class Entry(
        val manga: MangaMeta? = null,
        val migrationVersion: Int = 0,
        val chapters: Map<String, ChapterMeta> = emptyMap(),
    )

    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    /** [mangaId]'s facts, with its chapters' if [chapters]; null when there is nothing to keep. */
    suspend fun export(mangaId: Long, chapters: Boolean): String? {
        val chapterMetas = if (chapters) {
            val urls = store.chapterUrls(mangaId)
            store.chapterMetas(mangaId).mapNotNull { (id, meta) -> urls[id]?.let { it to meta } }.toMap()
        } else {
            emptyMap()
        }
        val entry = Entry(store.mangaMeta(mangaId), store.migrationVersion(mangaId), chapterMetas)
        if (entry == Entry()) return null
        return json.encodeToString(Entry.serializer(), entry)
    }

    /** Puts back what [export] wrote, once Mihon has restored the series [url] of [sourceId] and its chapters. */
    suspend fun restore(sourceId: Long, url: String, raw: String?) {
        raw ?: return
        try {
            val entry = json.decodeFromString(Entry.serializer(), raw)
            val mangaId = store.mangaId(sourceId, url) ?: return
            entry.manga?.let { store.saveManga(mangaId, it) }
            if (entry.migrationVersion > store.migrationVersion(mangaId)) {
                store.setMigrationVersion(mangaId, entry.migrationVersion)
            }
            if (entry.chapters.isNotEmpty()) store.replaceChapters(mangaId, entry.chapters)
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Couldn't restore preview metadata of $url" }
        }
    }
}
