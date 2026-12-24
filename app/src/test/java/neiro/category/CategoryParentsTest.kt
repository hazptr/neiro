package neiro.category

import eu.kanade.tachiyomi.data.backup.create.creators.CategoriesBackupCreator
import eu.kanade.tachiyomi.data.backup.models.BackupCategory
import eu.kanade.tachiyomi.data.backup.restore.restorers.CategoriesRestorer
import io.kotest.matchers.shouldBe
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoBuf
import kotlinx.serialization.protobuf.ProtoNumber
import neiro.db.TestDatabase
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tachiyomi.data.category.CategoryRepositoryImpl
import tachiyomi.domain.category.interactor.GetCategories

class CategoryParentsTest {

    private val opened = mutableListOf<TestDatabase>()

    private fun open() = TestDatabase().also { opened += it }

    @AfterEach
    fun tearDown() = opened.forEach { it.close() }

    @Test
    fun `nesting is one level, never the default category or a category under itself`() = runTest {
        val t = open()
        (1L..5L).forEach { t.category(it) }
        val parents = CategoryParents(t.db)

        parents.setParent(2, 1) shouldBe true
        parents.setParent(3, 1) shouldBe true
        // A child can't be a parent, a parent can't be a child
        parents.setParent(4, 2) shouldBe false
        parents.setParent(1, 4) shouldBe false
        // Itself, the default category, a category that doesn't exist
        parents.setParent(4, 4) shouldBe false
        parents.setParent(4, 0) shouldBe false
        parents.store(listOf(NestRow(4, null), NestRow(0, 4))) shouldBe false
        parents.setParent(4, 9) shouldBe false
        parents.store(listOf(NestRow(4, null), NestRow(9, 4))) shouldBe false
        parents.get() shouldBe mapOf(2L to 1L, 3L to 1L)

        // A child moves to another parent; once top-level again, it may be a parent
        parents.setParent(3, 4) shouldBe true
        parents.setParent(2, null)
        parents.setParent(5, 2) shouldBe true
        parents.get() shouldBe mapOf(3L to 4L, 5L to 2L)
    }

    @Test
    fun `deleting a parent or a child drops the nesting, and observers see it`() = runTest {
        val t = open()
        (1L..4L).forEach { t.category(it) }
        val parents = CategoryParents(t.db)
        val repository = CategoryRepositoryImpl(t.database)
        parents.setParent(2, 1)
        parents.setParent(4, 3)

        val seen = Channel<Map<Long, Long>>(Channel.UNLIMITED)
        val collector = backgroundScope.launch(Dispatchers.IO) { parents.observe().collect { seen.send(it) } }
        suspend fun next() = withContext(Dispatchers.Default) { withTimeout(5_000) { seen.receive() } }
        next() shouldBe mapOf(2L to 1L, 4L to 3L)

        repository.delete(1)
        next() shouldBe mapOf(4L to 3L)
        repository.delete(4)
        next() shouldBe emptyMap()
        parents.setParent(2, 3)
        next() shouldBe mapOf(2L to 3L)
        collector.cancel()
    }

    @Test
    fun `a backup carries parents by name and restores them after the categories`() = runTest {
        val source = open()
        listOf("A", "B", "C", "D").forEachIndexed { i, name -> source.category(i + 1L, name) }
        val sourceParents = CategoryParents(source.db)
        sourceParents.setParent(2, 1)
        sourceParents.setParent(3, 1)
        val creator = CategoriesBackupCreator(
            GetCategories(CategoryRepositoryImpl(source.database)),
            CategoryBackup(sourceParents, mockk(relaxed = true)),
        )
        val serializer = BackupCategory.serializer()
        val backup = creator().map {
            ProtoBuf.decodeFromByteArray(serializer, ProtoBuf.encodeToByteArray(serializer, it))
        }
        backup.map { it.name to it.neiroParent } shouldBe
            listOf("A" to null, "B" to "A", "C" to "A", "D" to null)

        // The target has C already, nested under D: it keeps that
        val target = open()
        target.category(7, "D")
        target.category(8, "C")
        val targetParents = CategoryParents(target.db)
        targetParents.setParent(8, 7)
        val repository = CategoryRepositoryImpl(target.database)
        CategoriesRestorer(
            repository,
            GetCategories(repository),
            mockk(relaxed = true),
            CategoryBackup(targetParents, mockk(relaxed = true)),
        )(backup)

        val ids = repository.getAll().associate { it.name to it.id }
        targetParents.get() shouldBe mapOf(ids.getValue("B") to ids.getValue("A"), 8L to 7L)
    }

    @Test
    fun `a duplicate name restores to the category Mihon puts the series in, the last in order`() = runTest {
        val target = open()
        target.category(1, "Fav")
        target.category(2, "Fav")
        target.category(3, "Read")
        val parents = CategoryParents(target.db)
        parents.restore(listOf(BackupCategory("Read", 3, 0, 0, neiroParent = "Fav")))
        parents.get() shouldBe mapOf(3L to 2L)
    }

    private suspend fun TestDatabase.order() = column("SELECT id FROM category WHERE id > 0 ORDER BY `order`")

    @Test
    fun `every nesting keeps each child directly under its parent in the order`() = runTest {
        val t = open()
        (1L..4L).forEach { t.category(it) }
        val parents = CategoryParents(t.db)

        parents.setParent(4, 1) shouldBe true
        t.order() shouldBe listOf("1", "4", "2", "3")
        parents.setParent(2, 1) shouldBe true
        t.order() shouldBe listOf("1", "4", "2", "3")
        // Un-nested from inside its parent's block: after the block
        parents.setParent(4, null)
        t.order() shouldBe listOf("1", "2", "4", "3")
    }

    @Test
    fun `a restore orders the restored children under their parents`() = runTest {
        val t = open()
        t.category(1, "A")
        t.category(2, "B")
        t.category(3, "C")
        t.category(4, "D")
        val parents = CategoryParents(t.db)
        parents.restore(listOf(BackupCategory("D", 3, 0, 0, neiroParent = "A")))
        parents.get() shouldBe mapOf(4L to 1L)
        t.order() shouldBe listOf("1", "4", "2", "3")
    }

    @Test
    fun `a stored list writes nestings and order together, or nothing when a nesting is refused`() = runTest {
        val t = open()
        (1L..4L).forEach { t.category(it) }
        val parents = CategoryParents(t.db)
        parents.setParent(2, 1) shouldBe true

        // 3 under the child 2: refused, the new order rolls back with it
        parents.store(
            listOf(NestRow(4, null), NestRow(1, null), NestRow(2, 1), NestRow(3, 2)),
        ) shouldBe false
        parents.get() shouldBe mapOf(2L to 1L)
        t.order() shouldBe listOf("1", "2", "3", "4")

        parents.store(
            listOf(NestRow(3, null), NestRow(4, 3), NestRow(1, null), NestRow(2, null)),
        ) shouldBe true
        parents.get() shouldBe mapOf(4L to 3L)
        t.order() shouldBe listOf("3", "4", "1", "2")
        parents.rows() shouldBe listOf(NestRow(3, null), NestRow(4, 3), NestRow(1, null), NestRow(2, null))

        // A list missing a category, with the order the database has out of shape: stored arranged, the missing last
        t.category(5)
        parents.store(listOf(NestRow(1, null), NestRow(3, null), NestRow(2, 1), NestRow(4, 3))) shouldBe true
        t.order() shouldBe listOf("1", "2", "3", "4", "5")
    }

    @Test
    fun `a Mihon backup category decodes without a parent, and Mihon reads a Neiro one`() {
        val mihon = ProtoBuf.encodeToByteArray(MihonCategory.serializer(), MihonCategory("A", 3, 1, 4))
        ProtoBuf.decodeFromByteArray(BackupCategory.serializer(), mihon).neiroParent shouldBe null

        val neiro = BackupCategory("B", 2, 5, 6, neiroParent = "A")
        val read = ProtoBuf.decodeFromByteArray(
            MihonCategory.serializer(),
            ProtoBuf.encodeToByteArray(BackupCategory.serializer(), neiro),
        )
        read shouldBe MihonCategory("B", 2, 5, 6)
    }

    @Test
    fun `a backup with pictures of categories decodes without them`() {
        val old = OldCategory("A", 2, 5, 6, "B", OldImage(3, "/s/7", null), 1)
        listOf(old, old.copy(neiroImage = OldImage(0, null, byteArrayOf(1, 2, 3)))).forEach {
            val read = ProtoBuf.decodeFromByteArray(
                BackupCategory.serializer(),
                ProtoBuf.encodeToByteArray(OldCategory.serializer(), it),
            )
            listOf(read.name, read.order, read.id, read.flags, read.neiroParent, read.neiroLock) shouldBe
                listOf("A", 2L, 5L, 6L, "B", 1)
        }
    }

    /** `BackupCategory` until 0.21.3.42. */
    @Serializable
    data class OldCategory(
        @ProtoNumber(1) var name: String,
        @ProtoNumber(2) var order: Long = 0,
        @ProtoNumber(3) var id: Long = 0,
        @ProtoNumber(100) var flags: Long = 0,
        @ProtoNumber(9300) var neiroParent: String? = null,
        @ProtoNumber(9301) var neiroImage: OldImage? = null,
        @ProtoNumber(9302) var neiroLock: Int? = null,
    )

    @Serializable
    class OldImage(
        @ProtoNumber(1) val source: Long = 0,
        @ProtoNumber(2) val url: String? = null,
        @ProtoNumber(3) val picture: ByteArray? = null,
    )

    /** Mihon's own `BackupCategory`. */
    @Serializable
    data class MihonCategory(
        @ProtoNumber(1) var name: String,
        @ProtoNumber(2) var order: Long = 0,
        @ProtoNumber(3) var id: Long = 0,
        @ProtoNumber(100) var flags: Long = 0,
    )
}

/** Nests the category [id] under [parent], or not at all, in the stored list. */
internal suspend fun CategoryParents.setParent(id: Long, parent: Long?): Boolean =
    store(rows().map { if (it.id == id) it.copy(parent = parent) else it })
