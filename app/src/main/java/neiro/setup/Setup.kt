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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import mihon.core.metro.metroGraph
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Explore
import mihon.icons.materialsymbols.rounded.Storage
import neiro.data.db.NeiroDb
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

    /** The app, with setup's panel at its foot. */
    PANEL,

    DONE,
}

/**
 * [done] is final. [inside] is whether the app itself was seen already: a library that fills up behind the first screen
 * stays behind it until the restore ends, and an update never shows it.
 */
internal fun setupStage(done: Boolean, inside: Boolean, libraryEmpty: Boolean, restoring: Boolean): SetupStage = when {
    done -> SetupStage.DONE
    !inside && (libraryEmpty || restoring) -> SetupStage.FIRST
    // Nothing to choose between yet
    libraryEmpty && !restoring -> SetupStage.DONE
    else -> SetupStage.PANEL
}

@OptIn(ExperimentalCoroutinesApi::class)
@Inject
@SingleIn(AppScope::class)
class Setup(
    preferenceStore: PreferenceStore,
    basePreferences: BasePreferences,
    restore: Restore,
    db: NeiroDb,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val done = preferenceStore.getBoolean(DONE, false)

    /** Mihon's flag for its onboarding, so an update from any Neiro has it. */
    private val inside = basePreferences.shownOnboardingFlow

    /** On for new installs until they were asked. */
    val askNotifications = preferenceStore.getBoolean(ASK_NOTIFICATIONS, false)

    // Read again after each change of either, so a restore's end never meets the library from before it
    private val library: Flow<Pair<Boolean, Boolean>> =
        combine(restore.running, db.followed("manga")) { restoring, _ -> restoring }
            .mapLatest { restoring ->
                val hasSeries = db.queryOne("SELECT 1 FROM manga WHERE user_favorite_at IS NOT NULL LIMIT 1") { true }
                (hasSeries == null) to restoring
            }
            .distinctUntilChanged()

    /** Null until it's known. */
    val libraryEmpty: StateFlow<Boolean?> = library.mapLatest { it.first }
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    /** Null until it's known. */
    val stage: StateFlow<SetupStage?> =
        combine(done.changes(), inside.changes(), library) { done, inside, (empty, restoring) ->
            setupStage(done, inside, empty, restoring)
        }
            .distinctUntilChanged()
            .onEach {
                when (it) {
                    SetupStage.FIRST -> Unit
                    SetupStage.PANEL -> inside.set(true)
                    SetupStage.DONE -> finish()
                }
            }
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000), SetupStage.DONE.takeIf { done.get() })

    /** From the first screen into the app; [restoring], its panel is there until the library is. */
    fun enter(restoring: Boolean) = if (restoring) inside.set(true) else finish()

    fun finish() {
        inside.set(true)
        done.set(true)
    }

    /** Sets up again, from the start with an empty library. */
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
         * look closest to it. A new install starts on Line and asks once for notifications
         * ([AskNotifications]).
         */
        fun onAppStart(preferenceStore: PreferenceStore, basePreferences: BasePreferences) {
            val look = LookPreferences(preferenceStore).look
            if (look.isSet() || preferenceStore.getBoolean(DONE, false).isSet()) return
            if (basePreferences.shownOnboardingFlow.get()) {
                look.set(Look.MATERIAL)
            } else {
                look.set(Look.LINE)
                preferenceStore.getBoolean(ASK_NOTIFICATIONS, false).set(true)
            }
        }
    }
}

/** Emits at once and whenever Mihon's [tables] change. */
internal fun NeiroDb.followed(vararg tables: String): Flow<Unit> = callbackFlow {
    val handle = onMihonChange(*tables) { trySend(Unit) }
    trySend(Unit)
    awaitClose { handle.close() }
}.conflate()

@ContributesTo(AppScope::class)
interface SetupGraph {
    val setup: Setup
    val restore: Restore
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
    val isEmpty by remember { Setup.instance }.libraryEmpty.collectAsStateWithLifecycle()
    val pick = rememberRestorePicker()
    val browse = EmptyScreenAction(MR.strings.browse, lookIcon(LookIcon.BROWSE, MaterialSymbols.Rounded.Explore)) {
        resultEventBus.sendResult<TabEvent>(result = TabEvent.Browse())
    }
    val restore = EmptyScreenAction(MR.strings.pref_restore_backup, MaterialSymbols.Rounded.Storage, pick)
    return if (isEmpty == true) listOf(browse, restore) else listOf(browse)
}
