package neiro.library

import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.debounce
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** The library's search once typing pauses; none is there at once, so the library doesn't wait for a search nobody typed. */
@OptIn(FlowPreview::class)
fun typed(query: Flow<String?>): Flow<String?> =
    query.debounce { if (it.isNullOrEmpty()) Duration.ZERO else 0.25.seconds }
