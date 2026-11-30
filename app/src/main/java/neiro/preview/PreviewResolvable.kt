package neiro.preview

import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.UriType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import logcat.LogPriority
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import tachiyomi.core.common.util.system.logcat
import eu.kanade.tachiyomi.source.ResolvableSource as PreviewResolvableSource
import eu.kanade.tachiyomi.source.online.ResolvableSource as MihonResolvableSource

/**
 * Opens shared links and searches for URLs with sources that implement the preview `ResolvableSource`, through Mihon's
 * own deep link flow: each such source is wrapped as Mihon's resolvable source and put first, so it wins over the
 * older interface.
 */
object PreviewResolvable {

    fun with(sources: List<Source>): List<Source> {
        val preview = sources.mapNotNull { source ->
            (source as? PreviewResolvableSource)?.let { Adapter(source, it) }
        }
        return if (preview.isEmpty()) sources else preview + sources
    }

    private class Adapter(
        private val source: Source,
        private val resolvable: PreviewResolvableSource,
    ) : MihonResolvableSource, Source by source {

        private val lock = Mutex()
        private var resolvedUri: String? = null
        private var resolved: PreviewResolvableSource.Resource.Manga? = null

        /** Mihon asks for the type without suspending, from its IO dispatcher; the answer is kept for the getters. */
        override fun getUriType(uri: String): UriType {
            val resource = runBlocking { resolve(uri) } ?: return UriType.Unknown
            return if (resource.chapter != null) UriType.Chapter else UriType.Manga
        }

        override suspend fun getManga(uri: String): SManga? = resolve(uri)?.manga

        override suspend fun getChapter(uri: String): SChapter? = resolve(uri)?.chapter

        private suspend fun resolve(uri: String): PreviewResolvableSource.Resource.Manga? = lock.withLock {
            if (uri == resolvedUri) return@withLock resolved
            val url = uri.trim().toHttpUrlOrNull()
            val resource = try {
                if (url != null && resolvable.canResolve(url)) {
                    resolvable.getResource(url) as? PreviewResolvableSource.Resource.Manga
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
