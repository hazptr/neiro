package neiro.covers

import android.app.Application
import android.content.Context
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.workDataOf
import eu.kanade.tachiyomi.util.system.workManager
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import mihon.app.di.appGraph
import neiro.preview.isWebUrl
import tachiyomi.domain.library.service.LibraryPreferences.Companion.DEVICE_NETWORK_NOT_METERED
import tachiyomi.domain.library.service.LibraryPreferences.Companion.DEVICE_ONLY_ON_WIFI
import tachiyomi.domain.manga.model.Manga
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaDuration

/** Loads the covers a restored library lacks, without waiting for each to be shown ([LibraryCoversWorker]). */
object LibraryCovers {
    private const val NAME = "LibraryCovers"
    internal const val SOURCES = "sources"

    /** WorkManager takes 10 KB of input. */
    private const val MAX_SOURCES = 1000

    /** The setup reloads the covers on screen once their source is there ([neiro.setup.MissingSources]): those go first. */
    internal val SETTLE = 3.seconds

    private val arrivals = Arrivals()

    /** From Mihon's `BackupRestorer`: a restore with library entries ended. */
    fun onRestored(context: Context) {
        LinkedCoversWorker.start(context)
        start(context, ExistingWorkPolicy.REPLACE, null)
    }

    /**
     * From Mihon's `AndroidSourceManager`: [sources] are loaded now, first those of the app's start. Covers that failed
     * without their source are tried again with it.
     */
    fun onSources(sources: Set<Long>) {
        val new = arrivals.of(sources)
        if (new.isEmpty()) return
        val context = Injekt.get<Application>()
        LinkedCoversWorker.onSources(context, new)
        start(context, ExistingWorkPolicy.APPEND_OR_REPLACE, new)
    }

    private fun start(context: Context, policy: ExistingWorkPolicy, sources: Set<Long>?) {
        val few = sources?.takeIf { it.size <= MAX_SOURCES }
        val request = OneTimeWorkRequestBuilder<LibraryCoversWorker>()
            .setConstraints(constraints(context))
            .setInitialDelay((if (sources == null) 0.seconds else SETTLE).toJavaDuration())
            .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
            .setInputData(workDataOf(SOURCES to few?.toLongArray()))
            .build()
        context.workManager.enqueueUniqueWork(NAME, policy, request)
    }

    /** The connection the automatic library update waits for, as `LibraryUpdateWorker.setupTask` asks for it. */
    internal fun constraints(context: Context): Constraints {
        val restrictions = context.appGraph.libraryPreferences.autoUpdateDeviceRestrictions.get()
        val isUnmetered = DEVICE_NETWORK_NOT_METERED in restrictions
        val isWifi = DEVICE_ONLY_ON_WIFI in restrictions
        val network = NetworkRequest.Builder().apply {
            addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            if (isWifi) addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            if (isUnmetered) addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        }.build()
        // The type only counts before Android 9
        return Constraints.Builder().setRequiredNetworkRequest(network, NetworkType.CONNECTED).build()
    }
}

/** Tells which sources came since the last time; at first none, those were here already. */
internal class Arrivals {
    private var known: Set<Long>? = null

    fun of(sources: Set<Long>): Set<Long> {
        val new = known?.let { sources - it }.orEmpty()
        known = sources.toSet()
        return new
    }
}

/** The series of [library] whose cover is to be loaded, by source, the most first. [sources]: only of these. */
internal fun coversToLoad(library: List<Manga>, sources: Set<Long>?, isStored: (Manga) -> Boolean): List<List<Manga>> =
    library
        .filter { sources == null || it.source in sources }
        // A local series' is a file
        .filter { it.thumbnailUrl?.let(::isWebUrl) == true }
        .distinctBy { it.thumbnailUrl }
        .filterNot(isStored)
        .groupBy { it.source }
        .values
        .sortedByDescending { it.size }

/**
 * [load]s all of each group, [perGroup] at a time in [groupsAtOnce] groups. A group with [giveUpAfter] failures in a row
 * is left at that: its site is down, or refuses.
 */
internal suspend fun <T> loadInGroups(
    groups: List<List<T>>,
    groupsAtOnce: Int = 8,
    perGroup: Int = 2,
    giveUpAfter: Int = 5,
    load: suspend (T) -> Boolean,
) = coroutineScope {
    val turns = Semaphore(groupsAtOnce)
    groups.forEach { group ->
        launch {
            turns.withPermit {
                val next = AtomicInteger()
                val failures = AtomicInteger()
                coroutineScope {
                    repeat(perGroup) {
                        launch {
                            while (failures.get() < giveUpAfter) {
                                val item = group.getOrNull(next.getAndIncrement()) ?: break
                                if (load(item)) failures.set(0) else failures.incrementAndGet()
                            }
                        }
                    }
                }
            }
        }
    }
}
