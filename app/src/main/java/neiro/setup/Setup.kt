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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import mihon.core.metro.metroGraph
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Explore
import mihon.icons.materialsymbols.rounded.Storage
import neiro.data.db.NeiroDb
import neiro.library.HiddenSeries
import neiro.look.Look
import neiro.look.LookIcon
import neiro.look.LookPreferences
import neiro.look.lookIcon
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.domain.manga.model.MangaCover
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.screens.EmptyScreenAction
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

/** Where the user is in setting the app up. */
enum class SetupStage {
    /** The first screen, in place of the app. */
    FIRST,

    DONE,
}

/** What the library is like while the app is set up. */
data class SetupLibrary(val isEmpty: Boolean, val isRestoring: Boolean)

/** [done] is final. [inside] is whether the app itself was seen already: with nothing to choose about, it stays. */
internal fun setupStage(done: Boolean, inside: Boolean, library: SetupLibrary): SetupStage = when {
    done -> SetupStage.DONE
    inside && library.isEmpty && !library.isRestoring -> SetupStage.DONE
    else -> SetupStage.FIRST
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

    /** Null until it's known. Read again after each change of either, so a restore's end never meets the library from before it. */
    val library: StateFlow<SetupLibrary?> =
        combine(restore.running, db.followed("manga")) { restoring, _ -> restoring }
            .mapLatest { restoring ->
                val hasSeries = db.queryOne("SELECT 1 FROM manga WHERE user_favorite_at IS NOT NULL LIMIT 1") { true }
                SetupLibrary(isEmpty = hasSeries == null, isRestoring = restoring)
            }
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    /** The library's newest covers, without those of locked series. */
    val covers: Flow<List<LibraryCover>> = combine(
        db.followed("manga").map {
            // A restore writes all the time
            delay(300.milliseconds)
            db.query(
                """
                SELECT id, remote_title, source_id, remote_cover, state_cover_last_modified FROM manga
                WHERE user_favorite_at IS NOT NULL AND remote_cover IS NOT NULL ORDER BY id DESC LIMIT 60
                """,
            ) {
                val id = getLong(0)!!
                LibraryCover(
                    title = getString(1)!!,
                    cover = MangaCover(
                        mangaId = id,
                        sourceId = getLong(2)!!,
                        isMangaFavorite = true,
                        url = getString(3),
                        lastModified = getLong(4)?.let(Instant::fromEpochMilliseconds),
                    ),
                )
            }
        },
        HiddenSeries.hidden,
    ) { covers, hidden -> covers.filter { it.cover.mangaId !in hidden } }

    /** Null until it's known. */
    val stage: StateFlow<SetupStage?> =
        combine(done.changes(), inside.changes(), library.filterNotNull(), ::setupStage)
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

/** The [cover] of a series in the library. */
data class LibraryCover(val title: String, val cover: MangaCover)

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
    val library by remember { Setup.instance }.library.collectAsStateWithLifecycle()
    val pick = rememberRestorePicker()
    val browse = EmptyScreenAction(MR.strings.browse, lookIcon(LookIcon.BROWSE, MaterialSymbols.Rounded.Explore)) {
        resultEventBus.sendResult<TabEvent>(result = TabEvent.Browse())
    }
    val restore = EmptyScreenAction(MR.strings.pref_restore_backup, MaterialSymbols.Rounded.Storage, pick)
    return if (library?.isEmpty == true) listOf(browse, restore) else listOf(browse)
}
