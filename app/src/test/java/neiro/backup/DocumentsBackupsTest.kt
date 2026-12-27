package neiro.backup

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test

class DocumentsBackupsTest {

    private class Shelf : BackupShelf<Int> {
        val names = LinkedHashMap<Int, String>()
        val pending = HashSet<Int>()
        private var last = 100

        override fun create(name: String): Int {
            val file = ++last
            names[file] = name
            pending += file
            return file
        }

        override fun publish(file: Int) {
            pending -= file
        }

        override fun delete(file: Int) {
            names -= file
            pending -= file
        }

        override fun list() = names.filterKeys { it !in pending }.map { it.value to it.key }
    }

    private fun name(day: Int, app: String = "app.neiro") = "${app}_2026-12-${"%02d".format(day)}_10-00-00.tachibk"

    private fun Shelf.save(name: String, write: (Int) -> String = { "uri" }) =
        runBlocking { DocumentsBackups.save(this@save, name, "app.neiro") { write(it) } }

    @Test
    fun `the newest four are kept, and files that aren't automatic backups of this app`() {
        val shelf = Shelf()
        val others = listOf("notes.txt", name(1, app = "app.neiro.next"), "app.neiro_mine.tachibk")
        others.forEachIndexed { index, name -> shelf.names[index] = name }
        // As MediaStore names one whose name a file from before a reinstall has
        shelf.names[50] = name(1).replace(".tachibk", " (1).tachibk")
        (2..6).forEach { shelf.save(name(it)) shouldBe "uri" }
        shelf.names.values.toList() shouldBe others + (3..6).map { name(it) }
    }

    @Test
    fun `one that fails leaves nothing behind and the older ones there`() {
        val shelf = Shelf()
        (1..4).forEach { val _ = shelf.save(name(it)) }
        val before = shelf.names.toMap()
        shouldThrow<IllegalStateException> { shelf.save(name(5)) { error("disk full") } }
        shelf.names shouldBe before
        shelf.pending shouldBe emptySet()
    }
}
