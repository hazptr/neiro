package neiro.migration

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Marks a bulk migration run in its coroutine context: what the run did with the downloads, said once when it ends. */
class MigrationRun : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<MigrationRun>

    internal val summary = DownloadsAnnouncer.Summary()
}
