package neiro.flows

import androidx.core.net.toUri
import mihon.core.metro.metroGraph
import neiro.setup.SetupGraph
import java.io.File

/** A file is named as a backup and is none: what is said of it holds all the same. */
class NotABackupFlow : Flow() {
    override val comics = emptyList<Comic>()

    override fun fill(home: Home) = home.isSetUp()

    override val parts = listOf<Phone.() -> Unit>({
        val file = File(notes, "notes.tachibk").apply { writeText("Milk, bread") }
        see("Library")
        graph.context.metroGraph<SetupGraph>().restore.check(file.toUri())
        see("Not a backup")
        tap("Details")
        see("Nothing in it is from a backup. Copy it again, or pick another file.")
    })
}
