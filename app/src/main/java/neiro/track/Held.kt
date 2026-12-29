package neiro.track

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import tachiyomi.core.common.preference.Preference

/**
 * What [preference] has, decoded once. With [hold] it changes only here until [save]: a run through thousands of series
 * would write all of it for each. Nothing else may write the preference.
 */
internal class Held<T>(private val preference: Preference<T>) {
    private val now by lazy { MutableStateFlow(preference.get()) }

    @Volatile
    private var isSaved = true

    fun get(): T = now.value

    fun changes(): StateFlow<T> = now

    fun set(value: T) {
        hold(value)
        save()
    }

    fun hold(value: T) {
        if (value == now.value) return
        now.value = value
        isSaved = false
    }

    fun save() {
        if (isSaved) return
        isSaved = true
        preference.set(now.value)
    }
}
