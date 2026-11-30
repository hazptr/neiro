package eu.kanade.tachiyomi.source

import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import okhttp3.HttpUrl

/** A source that resolves its own web URLs to series and chapters. Not [eu.kanade.tachiyomi.source.online.ResolvableSource]. */
interface ResolvableSource {

    fun canResolve(url: HttpUrl): Boolean

    suspend fun getResource(url: HttpUrl): Resource

    sealed interface Resource {

        data class Manga(
            val manga: SManga,
            val chapter: SChapter? = null,
        ) : Resource
    }
}
