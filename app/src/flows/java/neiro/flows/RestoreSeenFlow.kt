package neiro.flows

import androidx.core.net.toUri
import eu.kanade.tachiyomi.data.backup.restore.RestoreOptions
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.util.system.notificationManager
import mihon.core.metro.metroGraph
import neiro.setup.SetupGraph
import org.junit.Assert.assertTrue
import java.io.File
import kotlin.time.Duration.Companion.minutes

/** The page of a restore says that it is over: no notification comes down over it. One does once the user is away. */
class RestoreSeenFlow : Flow() {
    override val comics = emptyList<Comic>()

    override fun fill(home: Home) = home.isSetUp()

    override val parts = listOf<Phone.() -> Unit>({
        val backup = File(notes, "app.neiro_2026-12-30_22-24.tachibk")
        backup.writeBytes(javaClass.getResource("/neiro/backup/next-24.tachibk")!!.readBytes())
        val restore = graph.context.metroGraph<SetupGraph>().restore
        see("Library")
        restore.start(backup.toUri(), RestoreOptions())
        see("Restored")
        clock.pass(1.minutes)
        assertTrue("Told twice\n$this", !isNotified())

        leave { restore.start(backup.toUri(), RestoreOptions()).also { until("a notification") { isNotified() } } }
    })

    private fun Phone.isNotified() =
        graph.context.notificationManager.activeNotifications.any { it.id == Notifications.ID_RESTORE_COMPLETE }
}
