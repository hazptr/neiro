package neiro.setup

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.result.LocalResultEventBus
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.domain.base.BasePreferences
import eu.kanade.tachiyomi.ui.home.TabEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import mihon.core.metro.metroGraph
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Explore
import mihon.icons.materialsymbols.rounded.Storage
import neiro.data.db.NeiroDb
import neiro.home.HomeLayout
import neiro.home.HomePreferences
import neiro.look.Look
import neiro.look.LookIcon
import neiro.look.LookPreferences
import neiro.look.lookIcon
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.screens.EmptyScreenAction
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/** Where the user is in setting the app up. */
enum class SetupStage {
    /** The first screen, in place of the app. */
    FIRST,

    /** After the update from a Neiro without looks: how the app is to look ([SetupWays]). */
    UPDATED,

    DONE,
}

/**
 * [done] is final. [inside] is whether the app itself was seen already, which without [done] only an update from a Neiro
 * without this setup leaves: with nothing to choose about, it stays.
 */
internal fun setupStage(done: Boolean, inside: Boolean, isEmpty: Boolean): SetupStage = when {
    done -> SetupStage.DONE
    inside -> if (isEmpty) SetupStage.DONE else SetupStage.UPDATED
    else -> SetupStage.FIRST
}

@Inject
@SingleIn(AppScope::class)
class Setup(
    preferenceStore: PreferenceStore,
    basePreferences: BasePreferences,
    db: NeiroDb,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val done = preferenceStore.getBoolean(DONE, false)

    /** Mihon's flag for its onboarding, so an update from any Neiro has it. */
    private val inside = basePreferences.shownOnboardingFlow

    /** On for new installs until setup asked ([rememberNotificationsFirst]). */
    val askNotifications = preferenceStore.getBoolean(ASK_NOTIFICATIONS, false)

    /** Whether nothing is in the library, null until it's known. */
    val isEmpty: StateFlow<Boolean?> = db.followed("manga")
        .map { db.queryOne("SELECT 1 FROM manga WHERE user_favorite_at IS NOT NULL LIMIT 1") { true } == null }
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    /** Null until it's known. */
    val stage: StateFlow<SetupStage?> =
        combine(done.changes(), inside.changes(), isEmpty.filterNotNull(), ::setupStage)
            .distinctUntilChanged()
            .onEach { if (it == SetupStage.DONE) finish() }
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000), SetupStage.DONE.takeIf { done.get() })

    fun finish() {
        inside.set(true)
        done.set(true)
    }

    /** Sets up again. */
    fun again() {
        inside.set(false)
        done.set(false)
    }

    companion object {
        private val DONE = Preference.appStateKey("neiro_setup_done")
        private val ASK_NOTIFICATIONS = Preference.appStateKey("neiro_ask_notifications")

        val instance: Setup by lazy { Injekt.get<Application>().metroGraph<SetupGraph>().setup }

        /**
         * The first start decides what the app starts as. An update keeps what it had, so it stays with Material, the
         * look closest to it, and with its tabs. A new install starts on Line, and its setup asks for notifications.
         */
        fun onAppStart(preferenceStore: PreferenceStore, basePreferences: BasePreferences) {
            val look = LookPreferences(preferenceStore).look
            if (look.isSet() || preferenceStore.getBoolean(DONE, false).isSet()) return
            if (basePreferences.shownOnboardingFlow.get()) {
                look.set(Look.MATERIAL)
                HomePreferences(preferenceStore).layout = HomeLayout.LIBRARY_FIRST
            } else {
                look.set(Look.LINE)
                preferenceStore.getBoolean(ASK_NOTIFICATIONS, false).set(true)
            }
        }
    }
}

@ContributesTo(AppScope::class)
interface SetupGraph {
    val setup: Setup
    val restore: Restore
    val otherFolder: OtherFolder
    val missingSources: MissingSources
    val needs: Needs
}

/** Whether setup is over: until then the app asks for nothing on its own. */
@Composable
fun isSetUp(): Boolean = remember { Setup.instance }.stage.collectAsStateWithLifecycle().value == SetupStage.DONE

/** What an empty page offers while there is nothing to read: sources, and with an empty library a backup. */
@Composable
fun emptyLibraryActions(): List<EmptyScreenAction> {
    val resultEventBus = LocalResultEventBus.current
    val isEmpty by remember { Setup.instance }.isEmpty.collectAsStateWithLifecycle()
    val pick = rememberRestorePicker()
    val browse = EmptyScreenAction(MR.strings.browse, lookIcon(LookIcon.BROWSE, MaterialSymbols.Rounded.Explore)) {
        resultEventBus.sendResult<TabEvent>(result = TabEvent.Browse())
    }
    val restore = EmptyScreenAction(MR.strings.pref_restore_backup, MaterialSymbols.Rounded.Storage, pick)
    return if (isEmpty == true) listOf(browse, restore) else listOf(browse)
}
