package neiro.series

import android.content.SharedPreferences
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * A [SharedPreferences] in memory. Edits apply at once; the listeners registered when an edit applies hear of it
 * later, on one other thread, as the platform posts them to the main thread. A commit is an apply that reports
 * [failCommits]. With [tellsAtOnce] the listeners hear of it before the edit returns, for tests in virtual time.
 */
class FakeSharedPreferences(
    initial: Map<String, Any> = emptyMap(),
    private val tellsAtOnce: Boolean = false,
) : SharedPreferences {

    private val values = HashMap<String, Any>(initial)
    private val listeners = LinkedHashSet<SharedPreferences.OnSharedPreferenceChangeListener>()
    private val main = Executors.newSingleThreadExecutor { Thread(it, "fake-main").apply { isDaemon = true } }

    private var getAllHook: Pair<Int, () -> Unit>? = null

    /** While true, [SharedPreferences.Editor.commit] fails to reach the disk: as on Android, memory still changes. */
    @Volatile
    var failCommits = false

    /** How many commits there were. */
    @Volatile
    var commits = 0
        private set

    /** How often something was written, and how many characters of text in all. */
    var edits = 0
        private set
    var written = 0L
        private set

    /** Runs [action] once, right after the [calls]-th [getAll] from now has read the preferences. */
    @Synchronized
    fun afterGetAll(calls: Int, action: () -> Unit) {
        getAllHook = calls to action
    }

    override fun getAll(): Map<String, *> {
        val (all, action) = synchronized(this) {
            val hook = getAllHook
            val due = hook?.takeIf { it.first == 1 }?.second
            getAllHook = hook?.takeIf { it.first > 1 }?.let { (calls, action) -> calls - 1 to action }
            HashMap(values) to due
        }
        action?.invoke()
        return all
    }

    /** Whether anyone listens: an edit before that is heard by none. */
    val isListenedTo: Boolean
        @Synchronized get() = listeners.isNotEmpty()

    /** Returns once the listeners heard of every edit applied so far. */
    fun awaitListeners() {
        main.submit {}.get(5, TimeUnit.SECONDS)
    }

    @Synchronized override fun getString(key: String, defValue: String?) = values[key] as String? ?: defValue

    @Suppress("UNCHECKED_CAST")
    @Synchronized
    override fun getStringSet(key: String, defValues: Set<String>?) = values[key] as Set<String>? ?: defValues

    @Synchronized override fun getInt(key: String, defValue: Int) = values[key] as Int? ?: defValue

    @Synchronized override fun getLong(key: String, defValue: Long) = values[key] as Long? ?: defValue

    @Synchronized override fun getFloat(key: String, defValue: Float) = values[key] as Float? ?: defValue

    @Synchronized override fun getBoolean(key: String, defValue: Boolean) = values[key] as Boolean? ?: defValue

    @Synchronized override fun contains(key: String) = key in values

    override fun edit(): SharedPreferences.Editor = Editor()

    @Synchronized
    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener,
    ) {
        listeners += listener
    }

    @Synchronized
    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener,
    ) {
        listeners -= listener
    }

    private inner class Editor : SharedPreferences.Editor {
        private val changes = LinkedHashMap<String, Any?>()
        private var clear = false

        override fun putString(key: String, value: String?) = put(key, value)
        override fun putStringSet(key: String, values: Set<String>?) = put(key, values?.toSet())
        override fun putInt(key: String, value: Int) = put(key, value)
        override fun putLong(key: String, value: Long) = put(key, value)
        override fun putFloat(key: String, value: Float) = put(key, value)
        override fun putBoolean(key: String, value: Boolean) = put(key, value)
        override fun remove(key: String) = put(key, null)
        override fun clear() = apply { clear = true }

        private fun put(key: String, value: Any?) = apply { changes[key] = value }

        override fun commit(): Boolean {
            commits++
            apply()
            return !failCommits
        }

        override fun apply() {
            val notify = synchronized(this@FakeSharedPreferences) {
                if (clear) values.clear()
                edits++
                written += changes.values.sumOf { (it as? String)?.length ?: 0 }
                changes.forEach { (key, value) -> if (value == null) values.remove(key) else values[key] = value }
                listeners.toList()
            }
            val keys = changes.keys.toList()
            val tell = Runnable {
                keys.forEach { key -> notify.forEach { it.onSharedPreferenceChanged(this@FakeSharedPreferences, key) } }
            }
            if (tellsAtOnce) tell.run() else main.execute(tell)
        }
    }
}
