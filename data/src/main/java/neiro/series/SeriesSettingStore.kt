package neiro.series

import kotlinx.coroutines.flow.Flow
import neiro.library.SeriesKey
import tachiyomi.core.common.preference.Preference
import tachiyomi.domain.manga.model.Manga

/**
 * Each series' own settings, by their names. What is set reads so at once and is stored in the background, and goes with
 * its series. Only [get], [set], [changes] and [copy] may be called inside a database transaction.
 */
interface SeriesSettingStore {

    /** The value of [name] for [key], or null when the series has none. */
    fun get(key: SeriesKey, name: String): String?

    /** Sets [name] of [key] to [value]; null removes it. Kept only while the series is in the database. */
    fun set(key: SeriesKey, name: String, value: String?)

    /** [set], returning once the value is stored; throws what failed that. */
    suspend fun setNow(key: SeriesKey, name: String, value: String?)

    /** Emits at once and after every change of any setting. */
    fun changes(): Flow<Unit>

    /** Returns once everything set so far is stored, or failed. */
    suspend fun flush()

    /**
     * Gives [to] what [join] makes of its own [name] and the one [from] has, which is that one if not said. Part of the
     * caller's database transaction when there is one.
     */
    suspend fun copy(
        from: SeriesKey,
        to: SeriesKey,
        name: String,
        join: (own: String?, its: String?) -> String? = { _, its -> its },
    )

    /** [name] of [manga] as a [Preference]: [encode] returns null for a value that means "none". */
    fun <T> preference(
        manga: Manga,
        name: String,
        default: T,
        encode: (T) -> String?,
        decode: (String) -> T,
    ): Preference<T> = preference(SeriesKey.of(manga), name, default, encode, decode)

    fun <T> preference(
        key: SeriesKey,
        name: String,
        default: T,
        encode: (T) -> String?,
        decode: (String) -> T,
    ): Preference<T>

    /**
     * Changes the default of [name], a series' own choice over a default kept elsewhere, to what [manga] shows. Its
     * choice goes, with [applyToExisting] that of every library series too. Without, [pins] are given to those that have
     * none. Choices equal to [following], the new default's, go, so those series follow it.
     *
     * The choices and the default change together, in one transaction, even when the caller is cancelled meanwhile:
     * [commitDefault] writes the default to disk as its last step, returning false when that failed, which rolls it back
     * and calls [restoreDefault]. When the transaction fails, neither changes.
     */
    suspend fun changeDefault(
        manga: Manga,
        name: String,
        applyToExisting: Boolean,
        commitDefault: () -> Boolean,
        restoreDefault: () -> Unit,
        pins: List<Pin> = emptyList(),
        following: String? = null,
    )

    /** The choice [value] for library series without one: all, or those whose chapter flags are [flags] under [mask]. */
    class Pin(val value: String, val mask: Long = 0, val flags: Long = 0)

    /** The [name] of every series that has one and is on a tracker, once for each of those links. */
    suspend fun ofLinked(name: String): List<OfLinked>

    class OfLinked(val value: String, val mangaId: Long, val trackerId: Long, val remoteId: Long)
}
