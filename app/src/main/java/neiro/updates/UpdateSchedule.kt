package neiro.updates

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.text.format.DateUtils
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import androidx.work.WorkInfo
import dev.icerock.moko.resources.StringResource
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.presentation.more.settings.Preference
import eu.kanade.presentation.more.settings.widget.TextPreferenceWidget
import eu.kanade.tachiyomi.data.library.LibraryUpdateWorker
import eu.kanade.tachiyomi.util.system.workManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import mihon.core.navigation.LocalNavigator
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Refresh
import neiro.look.LookIcon
import neiro.look.lookIcon
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds

/** When the automatic library update comes. */
sealed interface NextUpdate {
    /** Automatic updates are off. */
    data object Off : NextUpdate

    /** Running now. */
    data object Running : NextUpdate

    /** Not before [at], [minutes] from now. */
    data class At(val at: Long, val minutes: Long) : NextUpdate

    /** Due, but held back until [reason] is over. */
    data class Waiting(val reason: HoldReason) : NextUpdate

    /** Due with nothing in its way: Android starts it when it sees fit. */
    data object Due : NextUpdate
}

/** What holds a due automatic update back. */
enum class HoldReason(val label: StringResource) {
    NoNetwork(MR.strings.neiro_updates_wait_network),
    Wifi(MR.strings.neiro_updates_wait_wifi),
    Metered(MR.strings.neiro_updates_wait_unmetered),
    Charging(MR.strings.neiro_updates_wait_charging),
    BatteryLow(MR.strings.neiro_updates_wait_battery),
}

/** What the update's restrictions are checked against. */
data class DeviceState(
    val online: Boolean,
    val wifi: Boolean,
    val unmetered: Boolean,
    val charging: Boolean,
    val batteryLow: Boolean,
)

/** The automatic library update's schedule, as WorkManager has it. */
@Inject
@SingleIn(AppScope::class)
class UpdateSchedule(private val context: Context, private val preferences: LibraryPreferences) {

    /** The next automatic update: now, then after each change, the device's state checked every few seconds. */
    val next: Flow<NextUpdate> = combine(
        context.workManager.getWorkInfosForUniqueWorkFlow(LibraryUpdateWorker.WORK_NAME_AUTO),
        preferences.autoUpdateInterval.changes(),
        preferences.autoUpdateDeviceRestrictions.changes(),
        flow {
            while (true) {
                emit(Unit)
                delay(CHECK_EVERY)
            }
        },
    ) { works, interval, restrictions, _ ->
        val work = works.firstOrNull { !it.state.isFinished }
        next(
            interval = interval,
            running = work?.state == WorkInfo.State.RUNNING,
            dueAt = work?.takeIf { it.state == WorkInfo.State.ENQUEUED }?.nextScheduleTimeMillis,
            now = Clock.System.now().toEpochMilliseconds(),
            restrictions = restrictions,
            device = ::device,
        )
    }
        .distinctUntilChanged()
        .flowOn(Dispatchers.IO)

    /** What of the device the automatic update's restrictions don't allow now; null when it may run. */
    fun held(): HoldReason? = held(preferences.autoUpdateDeviceRestrictions.get(), device())

    private fun device(): DeviceState {
        val connectivity = context.getSystemService<ConnectivityManager>()
        val network = connectivity?.getNetworkCapabilities(connectivity.activeNetwork)
        val battery = ContextCompat.registerReceiver(
            context,
            null,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val charging = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        return DeviceState(
            online = network?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true,
            wifi = network?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true,
            unmetered = network?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true,
            charging = charging,
            batteryLow = !charging && level >= 0 && level * 100 <= scale * LOW_BATTERY_PERCENT,
        )
    }

    companion object {
        /** Android's own limit for a low battery on most devices. */
        private const val LOW_BATTERY_PERCENT = 15

        private val CHECK_EVERY = 15.seconds

        /** The next update for the job due at [dueAt] (null: not scheduled), or [running]. */
        fun next(
            interval: Int,
            running: Boolean,
            dueAt: Long?,
            now: Long,
            restrictions: Set<String>,
            device: () -> DeviceState,
        ): NextUpdate = when {
            running -> NextUpdate.Running
            interval <= 0 -> NextUpdate.Off
            dueAt == null || dueAt == Long.MAX_VALUE -> NextUpdate.Due
            dueAt > now -> NextUpdate.At(dueAt, (dueAt - now) / 60_000)
            else -> held(restrictions, device())?.let(NextUpdate::Waiting) ?: NextUpdate.Due
        }

        /** What of [device] the update's [restrictions] don't allow, the network first. */
        fun held(restrictions: Set<String>, device: DeviceState): HoldReason? = when {
            !device.online -> HoldReason.NoNetwork
            LibraryPreferences.DEVICE_ONLY_ON_WIFI in restrictions && !device.wifi -> HoldReason.Wifi
            LibraryPreferences.DEVICE_NETWORK_NOT_METERED in restrictions && !device.unmetered -> HoldReason.Metered
            LibraryPreferences.DEVICE_CHARGING in restrictions && !device.charging -> HoldReason.Charging
            device.batteryLow -> HoldReason.BatteryLow
            else -> null
        }

        /** The text for WorkManager's [reason] for stopping an update; null when it says nothing useful. */
        fun stopLabel(reason: Int?): StringResource? = when (reason) {
            WorkInfo.STOP_REASON_CONSTRAINT_CONNECTIVITY -> MR.strings.neiro_updates_stop_network

            WorkInfo.STOP_REASON_CONSTRAINT_CHARGING -> MR.strings.neiro_updates_stop_charging

            WorkInfo.STOP_REASON_CONSTRAINT_BATTERY_NOT_LOW -> MR.strings.neiro_updates_wait_battery

            WorkInfo.STOP_REASON_TIMEOUT,
            WorkInfo.STOP_REASON_QUOTA,
            WorkInfo.STOP_REASON_FOREGROUND_SERVICE_TIMEOUT,
            -> MR.strings.neiro_updates_stop_time

            else -> null
        }
    }
}

/** [next] in a few words. */
@Composable
internal fun nextUpdateText(next: NextUpdate): String = when (next) {
    NextUpdate.Off -> stringResource(MR.strings.neiro_updates_auto_off)

    NextUpdate.Running -> stringResource(MR.strings.neiro_updates_running)

    NextUpdate.Due -> stringResource(MR.strings.neiro_updates_due)

    is NextUpdate.At -> stringResource(
        MR.strings.neiro_updates_next,
        DateUtils.getRelativeTimeSpanString(next.at, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS),
    )

    is NextUpdate.Waiting -> stringResource(next.reason.label)
}

/** Library settings' row for the updates screen, with the next automatic update. */
@Composable
fun libraryUpdatesPreference(): Preference.PreferenceItem.TextPreference {
    val navigator = LocalNavigator.current
    val next by remember { updatesGraph().updateSchedule.next }.collectAsState(initial = null)
    return Preference.PreferenceItem.TextPreference(
        title = stringResource(MR.strings.neiro_updates_title),
        subtitle = next?.let { nextUpdateText(it) },
        onClick = { navigator.push(LibraryUpdatesRoute) },
    )
}

/** More's row for the same. */
@Composable
fun LibraryUpdatesRow() {
    val item = libraryUpdatesPreference()
    TextPreferenceWidget(
        title = item.title,
        subtitle = item.subtitle?.toString(),
        icon = lookIcon(LookIcon.UPDATES, MaterialSymbols.Rounded.Refresh),
        onPreferenceClick = item.onClick,
    )
}
