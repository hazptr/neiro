package neiro.reader

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.ui.reader.setting.ReadingMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import neiro.library.SeriesKey
import neiro.series.SeriesSettings
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.PreferredReadingMode

/**
 * The default reading mode Automatic: each series in the mode its pages are made for. By its source's word, else the
 * shape of its pages ([FirstOpening]), else its tags and language ([SeriesHints]), else Mihon's default, which stays the
 * last mode picked there: Mihon can't read a value of its own for Automatic. On until a mode was picked.
 */
@Inject
@SingleIn(AppScope::class)
class AutomaticMode(
    private val preferences: ReaderPreferences,
    preferenceStore: PreferenceStore,
    private val seriesSettings: SeriesSettings,
) {
    private val default = preferences.defaultReadingMode
    private val picked = preferenceStore.getBoolean("pref_neiro_automatic_reading_mode", true)
    private val judged = MutableStateFlow(0)

    private val isOn: Boolean
        get() = if (picked.isSet()) picked.get() else !default.isSet()

    /** The setting: a mode's value, or [AUTOMATIC]. */
    val choice: Preference<Int> = Choice()

    /** Emits at once and whenever series without their own mode may have another. */
    val changes: Flow<Any> = combine(choice.changes(), judged, ::Pair)

    /** What [manga] opens in without a mode of its own; null while the default is a mode. */
    fun of(manga: Manga): ReadingMode? = if (isOn) of(manga, shapeOf(manga)) else null

    /** [of] while Automatic is on, for pages of [shape], null as long as nobody looked. */
    fun of(manga: Manga, shape: PageShape?): ReadingMode {
        manga.preferredReadingMode?.let { return it.toReaderMode() }
        val hints = SeriesHints.of(manga)
        val fallback = ReadingMode.fromPreference(default.get())
        val isFallbackStrip = fallback.type is ReadingMode.ViewerType.Webtoon
        val isStrip = when (shape) {
            PageShape.STRIP -> true
            PageShape.PAGES -> false
            PageShape.UNSURE, null -> hints.isStrip ?: isFallbackStrip
        }
        return when {
            isStrip -> if (isFallbackStrip) fallback else ReadingMode.WEBTOON
            hints.direction != null -> hints.direction
            else -> if (isFallbackStrip) ReadingMode.RIGHT_TO_LEFT else fallback
        }
    }

    /** Whether the shape of [manga]'s pages counts and nobody has looked yet. */
    fun needsShape(manga: Manga): Boolean =
        isOn && manga.preferredReadingMode == null && shapeOf(manga) == null

    /** Keeps [shape], so that only the first opening of [manga] can change its mode. */
    fun remember(manga: Manga, shape: PageShape) {
        seriesSettings.set(SeriesKey.of(manga), SeriesSettings.PAGE_SHAPE, shape.name)
        judged.update { it + 1 }
    }

    private fun shapeOf(manga: Manga): PageShape? {
        val name = seriesSettings.get(SeriesKey.of(manga), SeriesSettings.PAGE_SHAPE) ?: return null
        return PageShape.entries.find { it.name == name }
    }

    private inner class Choice : Preference<Int> by default {
        override fun get(): Int = if (isOn) AUTOMATIC else default.get()

        override fun set(value: Int) {
            if (value != AUTOMATIC) default.set(value)
            picked.set(value == AUTOMATIC)
        }

        override fun changes(): Flow<Int> = combine(default.changes(), picked.changes()) { _, _ -> get() }

        override fun stateIn(scope: CoroutineScope): StateFlow<Int> =
            changes().stateIn(scope, SharingStarted.Eagerly, get())
    }

    companion object {
        /** A series' "use the default", which the default itself can't be. */
        val AUTOMATIC = ReadingMode.DEFAULT.flagValue
    }
}

/** The reader's mode for what a source names. */
internal fun PreferredReadingMode.toReaderMode(): ReadingMode = when (this) {
    PreferredReadingMode.RightToLeft -> ReadingMode.RIGHT_TO_LEFT
    PreferredReadingMode.LeftToRight -> ReadingMode.LEFT_TO_RIGHT
    PreferredReadingMode.LongStrip -> ReadingMode.WEBTOON
}

@ContributesTo(AppScope::class)
interface AutomaticModeGraph {
    val automaticMode: AutomaticMode
}
