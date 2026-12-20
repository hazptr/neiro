package neiro.backup

import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat

/**
 * Why a backup file can't be restored, as the restore screen shows it: "Backup file is corrupted" alone says nothing
 * about which read failed, so the reasons under it come along.
 */
object BackupErrors {

    /** Logs [e] with its causes and returns [describe] of it. */
    fun reported(e: Throwable, file: Any?): String {
        logcat(LogPriority.ERROR, e) { "Invalid backup file $file" }
        return describe(e)
    }

    /**
     * The message of [e] and of each of its causes, outermost first, joined by ": ". A wrapper whose message only
     * repeats its cause's is left out, and an exception without a message shows its class name.
     */
    fun describe(e: Throwable): String = generateSequence(e) { it.cause }
        .take(MAX_CAUSES)
        .filterNot { it.cause != null && it.message == it.cause.toString() }
        .map { it.message?.takeIf(String::isNotBlank) ?: it.javaClass.simpleName }
        .joinToString(": ")

    // A cause chain that loops back on itself still ends
    private const val MAX_CAUSES = 8
}
