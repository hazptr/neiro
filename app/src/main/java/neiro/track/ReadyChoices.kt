package neiro.track

import androidx.compose.runtime.Immutable
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore

/**
 * What the user changed in Ready and Check: the ticks of the series, and where they go. It stays when he leaves the page
 * or Android ends the app, until he has a series tracked or a new scan of it begins. Not in backups.
 */
@Inject
@SingleIn(AppScope::class)
class ReadyChoices(preferenceStore: PreferenceStore) {

    /**
     * [ticks]: those that aren't as they came, and any he took. [isLost]: it couldn't be read, so none is ticked or public
     * but by him.
     */
    @Immutable
    @Serializable
    internal data class Choices(
        val ticks: Map<Long, Boolean> = emptyMap(),
        val to: TrackTo = TrackTo(),
        val isLost: Boolean = false,
    )

    private val kept = Held(
        preferenceStore.getObjectFromString(
            key = Preference.appStateKey("neiro_tracking_choices"),
            defaultValue = Choices(),
            serializer = { Json.encodeToString(it) },
            deserializer = {
                try {
                    Json.decodeFromString<Choices>(it)
                } catch (_: IllegalArgumentException) {
                    Choices(to = TrackTo(isPrivate = true), isLost = true)
                }
            },
        ),
    )

    internal val now: StateFlow<Choices> get() = kept.changes()

    /** The user ticked the series [mangaId], or took that away. [isLeftOut]: it came without a tick. */
    internal fun tick(mangaId: Long, isTicked: Boolean, isLeftOut: Boolean) = change {
        // One he only put back as it came has no tick once he skips it
        val isAsItCame = isTicked && !isLeftOut && !it.isLost
        it.copy(ticks = if (isAsItCame) it.ticks - mangaId else it.ticks + (mangaId to isTicked))
    }

    internal fun setTo(to: TrackTo) = change { it.copy(to = to) }

    /** The user said what he wants of the series [mangaIds]. */
    internal fun settled(mangaIds: Collection<Long>) = change { it.copy(ticks = it.ticks - mangaIds.toSet()) }

    /** He has the series [mangaIds] looked through anew, and [alone][isAlone] or beside what he can still pick from. */
    internal fun begin(mangaIds: Collection<Long>, isAlone: Boolean) = change {
        val ticks = it.ticks - mangaIds.toSet()
        if (isAlone) Choices(ticks) else it.copy(ticks = ticks)
    }

    private fun change(to: (Choices) -> Choices) = synchronized(kept) { kept.set(to(kept.get())) }
}
