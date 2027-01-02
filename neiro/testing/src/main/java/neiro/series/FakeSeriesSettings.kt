package neiro.series

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import neiro.library.SeriesKey
import tachiyomi.core.common.preference.Preference
import tachiyomi.domain.manga.model.Manga

/** The settings of series in memory: [all] by their series and name. While [isBroken] none can be read. */
class FakeSeriesSettings : SeriesSettingStore {
    private val now = MutableStateFlow<Map<Pair<SeriesKey, String>, String>>(emptyMap())
    val all: Map<Pair<SeriesKey, String>, String> get() = now.value
    var isBroken = false

    override fun get(key: SeriesKey, name: String): String? = if (isBroken) null else now.value[key to name]

    override fun read(key: SeriesKey, name: String): String? {
        check(!isBroken) { "The series settings can't be read" }
        return get(key, name)
    }

    override fun set(key: SeriesKey, name: String, value: String?) =
        now.update { if (value == null) it - (key to name) else it + (key to name to value) }

    override suspend fun setNow(key: SeriesKey, name: String, value: String?) = set(key, name, value)

    override fun changes(): Flow<Unit> = now.map { }

    override suspend fun flush() = Unit

    override suspend fun copy(
        from: SeriesKey,
        to: SeriesKey,
        name: String,
        join: (own: String?, its: String?) -> String?,
    ) = set(to, name, join(read(to, name), read(from, name)))

    override fun <T> preference(
        key: SeriesKey,
        name: String,
        default: T,
        encode: (T) -> String?,
        decode: (String) -> T,
    ): Preference<T> = throw UnsupportedOperationException()

    override suspend fun changeDefault(
        manga: Manga,
        name: String,
        applyToExisting: Boolean,
        commitDefault: () -> Boolean,
        restoreDefault: () -> Unit,
        pins: List<SeriesSettingStore.Pin>,
        following: String?,
    ) = throw UnsupportedOperationException()
}
