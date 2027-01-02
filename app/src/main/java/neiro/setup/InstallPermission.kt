package neiro.setup

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.domain.base.BasePreferences
import eu.kanade.tachiyomi.util.system.startActivityOrToast
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import kotlin.time.Duration.Companion.seconds

/** Android's permission to install apps, asked for when a source is got and the installer picked needs it. */
@SingleIn(AppScope::class)
class InstallPermission internal constructor(
    /** The sources it is being asked for: some Android versions end the app over the answer. */
    private val wanted: Preference<String>,
    /** Whether installing asks the user each time. */
    private val asks: () -> Boolean,
    private val isGiven: () -> Boolean,
    /** Opens Android's page and returns once the user is back. */
    private val open: suspend () -> Unit,
) {
    @Inject
    constructor(context: Context, preferenceStore: PreferenceStore, basePreferences: BasePreferences) : this(
        wanted = preferenceStore.getString(Preference.appStateKey("neiro_install_wanted"), ""),
        asks = { basePreferences.extensionInstaller.get().requiresSystemPermission },
        isGiven = context.packageManager::canRequestPackageInstalls,
        open = {
            context.startActivityOrToast(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri())
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            val _ = withTimeoutOrNull(2.seconds) { AppInFront.gone() }
            AppInFront.back()
        },
    )

    private val turn = Mutex()

    /** Whether getting a source brings up Android's question. */
    val asksEachTime: Boolean get() = asks()

    /** Whether [sources] may be installed; asks when that isn't settled. */
    suspend fun await(sources: List<Long>): Boolean {
        if (!asks() || isGiven()) return true
        if (!turn.tryLock()) return false
        try {
            wanted.set(sources.joinToString(","))
            open()
            return isGiven()
        } finally {
            wanted.delete()
            turn.unlock()
        }
    }

    /** What the app was ended over while it asked, if it may be installed now. Only once. */
    fun leftOver(): List<Long> {
        if (turn.isLocked || !wanted.isSet()) return emptyList()
        val sources = wanted.get().split(',').mapNotNull(String::toLongOrNull)
        wanted.delete()
        return if (isGiven()) sources else emptyList()
    }
}

/** Whether the app is what the user sees; Android's questions only come up over it. */
internal object AppInFront {
    private val state get() = ProcessLifecycleOwner.get().lifecycle.currentStateFlow

    val isIt: Boolean get() = state.value.isAtLeast(Lifecycle.State.STARTED)

    suspend fun back() {
        val _ = state.first { it.isAtLeast(Lifecycle.State.RESUMED) }
    }

    suspend fun gone() {
        val _ = state.first { !it.isAtLeast(Lifecycle.State.STARTED) }
    }
}
