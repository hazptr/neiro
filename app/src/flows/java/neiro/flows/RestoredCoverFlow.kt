package neiro.flows

import androidx.core.net.toUri
import eu.kanade.tachiyomi.data.backup.create.BackupCreateWorker
import eu.kanade.tachiyomi.data.backup.create.BackupOptions
import eu.kanade.tachiyomi.data.backup.restore.BackupRestoreWorker
import eu.kanade.tachiyomi.data.backup.restore.RestoreOptions
import eu.kanade.tachiyomi.util.system.workManager
import neiro.flows.Sites.Companion.MYANIMELIST
import neiro.flows.Sites.Companion.SHELF
import org.junit.Assert.assertNull
import java.io.File
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** A cover taken from a tracker comes back with a backup restored offline, once there is a connection after a restart. */
class RestoredCoverFlow : Flow() {
    override val comics = listOf(
        Comic(
            "Moby-Dick",
            anilist = 101,
            myanimelist = 201,
            listed = 3,
            told = mapOf(MYANIMELIST to Told("Herman Melville", listOf("Sea"), "A whale.", cover = 300)),
        ),
    )

    override fun fill(home: Home) {
        home.isSetUp()
        home.library(comics)
    }

    private val Phone.backup get() = File(notes, "library.tachibk")

    override val parts = listOf<Phone.() -> Unit>({
        openPage("Moby-Dick")
        tap("More options")
        tap("Edit details")
        see("Summary")
        tap("Load details")
        see("Cover, from MyAnimeList")
        tap("Done")
        until("the cover") { coverWidth() == 300 }

        backup.createNewFile()
        BackupCreateWorker.startNow(graph.context, backup.toUri(), BackupOptions())
        until("the backup") { backup.length() > 0 }
        clock.pass(5.seconds)

        tap("More options")
        tap("Edit details")
        tap("Reset all")
        tap("Done")
        until("no cover") { coverWidth() == null }
        seeNo("A whale.")

        connect(false)
        BackupRestoreWorker.start(graph.context.workManager, backup.toUri(), RestoreOptions())
        see("A whale.")
        clock.pass(1.minutes)
        assertNull("Offline", coverWidth())
    }, {
        clock.pass(10.seconds)
        assertNull("Still offline", coverWidth())
        sites.slow[SHELF] = 1.seconds
        connect(true)
        until("the cover again", within = 5.minutes) { coverWidth() == 300 }
    })
}
