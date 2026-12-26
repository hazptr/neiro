package neiro.library

import dev.zacsweers.metro.Inject
import eu.kanade.tachiyomi.source.Source
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.debounce
import tachiyomi.domain.source.repository.StubSourceRepository
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.source.local.LocalSource
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** The library's search once typing pauses; none is there at once, so the library doesn't wait for a search nobody typed. */
@OptIn(FlowPreview::class)
fun typed(query: Flow<String?>): Flow<String?> =
    query.debounce { if (it.isNullOrEmpty()) Duration.ZERO else 0.25.seconds }

/**
 * What the library says of its series' sources: their names and languages. They are read from the database, where
 * Mihon keeps those of every source it has seen, as the extensions take a while to load at a start.
 */
@Inject
class LibrarySources(
    private val stored: StubSourceRepository,
    private val local: LocalSource,
    private val sourceManager: SourceManager,
) {
    /** The sources [ids], to name only; one never seen before waits for the extensions. */
    suspend fun named(ids: Set<Long>): Map<Long, Source> = ids.associateWith {
        if (it == LocalSource.ID) local else stored.getStubSource(it) ?: sourceManager.getOrStub(it)
    }
}
