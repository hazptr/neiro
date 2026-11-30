package tachiyomix.source

import eu.kanade.tachiyomi.source.model.SManga

/** One step of a source's self-migration; the app applies each library entry's pending versions in order. */
interface Migration {

    val version: Int

    suspend fun migrate(mangas: List<SManga>): List<Pair<String, SManga?>>
}
