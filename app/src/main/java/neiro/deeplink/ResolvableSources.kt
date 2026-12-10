package neiro.deeplink

import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.UriType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import eu.kanade.tachiyomi.source.ResolvableSource as TachiyomixResolvableSource
import eu.kanade.tachiyomi.source.online.ResolvableSource as MihonResolvableSource

/**
 * Opens shared links and searches for URLs with sources that implement tachiyomix's `ResolvableSource`, through
 * Mihon's own deep link flow: each such source is wrapped as Mihon's resolvable source and put first, so it wins
 * over the older interface. A resolved chapter opens in the reader, as Mihon's chapter links do.
 */
object ResolvableSources {

    fun with(sources: List<Source>): List<Source> {
        val wrapped = sources.mapNotNull { source ->
            (source as? TachiyomixResolvableSource)?.let { Adapter(source, it) }
        }
        return if (wrapped.isEmpty()) sources else wrapped + sources
    }

    private class Adapter(
        private val source: Source,
        private val resolvable: TachiyomixResolvableSource,
    ) : MihonResolvableSource, Source by source {

        private val lock = Mutex()
        private var resolvedUri: String? = null
        private var resolved: TachiyomixResolvableSource.Resource.Manga? = null

        /** Mihon asks for the type without suspending, from its IO dispatcher; the answer is kept for the getters. */
        override fun getUriType(uri: String): UriType {
            if (!isResolvable(uri)) return UriType.Unknown
            val resource = runBlocking { resolve(uri) } ?: return UriType.Unknown
            return if (resource.chapter != null) UriType.Chapter else UriType.Manga
        }

        override suspend fun getManga(uri: String): SManga? = resolve(uri)?.manga

        override suspend fun getChapter(uri: String): SChapter? = resolve(uri)?.chapter

        private fun isResolvable(uri: String): Boolean = try {
            resolvable.isResolvable(uri.trim())
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "${source.name} couldn't check $uri" }
            false
        }

        private suspend fun resolve(uri: String): TachiyomixResolvableSource.Resource.Manga? = lock.withLock {
            if (uri == resolvedUri) return@withLock resolved
            val resource = try {
                if (isResolvable(uri)) {
                    resolvable.resolve(uri.trim()) as? TachiyomixResolvableSource.Resource.Manga
                } else {
                    null
                }
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                logcat(LogPriority.WARN, e) { "${source.name} couldn't resolve $uri" }
                null
            }
            resolvedUri = uri
            resolved = resource
            resource
        }
    }
}
