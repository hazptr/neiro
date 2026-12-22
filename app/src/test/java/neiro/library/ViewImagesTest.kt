package neiro.library

import eu.kanade.tachiyomi.data.backup.create.creators.CategoriesBackupCreator
import eu.kanade.tachiyomi.data.backup.models.BackupCategory
import eu.kanade.tachiyomi.data.backup.restore.restorers.CategoriesRestorer
import io.kotest.matchers.shouldBe
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.protobuf.ProtoBuf
import neiro.category.CategoryBackup
import neiro.category.CategoryParents
import neiro.db.TestDatabase
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.data.category.CategoryRepositoryImpl
import tachiyomi.domain.category.interactor.GetCategories
import tachiyomi.domain.manga.model.Manga
import java.io.File
import kotlin.io.path.createTempDirectory

class ViewImagesTest {

    private val opened = mutableListOf<TestDatabase>()
    private val dirs = mutableListOf<File>()

    private fun open() = TestDatabase().also { opened += it }

    private fun images(t: TestDatabase): ViewImages {
        val dir = createTempDirectory().toFile().also { dirs += it }
        return ViewImages(t.db, dir, InMemoryPreferenceStore())
    }

    @AfterEach
    fun tearDown() {
        opened.forEach { it.close() }
        dirs.forEach { it.deleteRecursively() }
    }

    /** Gives the category [name] a picture, through a restore (a pick needs a decoder). */
    private suspend fun picture(images: ViewImages, name: String, bytes: ByteArray) {
        images.restore(listOf(BackupCategory(name, 0, 0, 0, neiroImage = BackupViewImage(picture = bytes))))
    }

    @Test
    fun `a backup carries a series by key and a picture's bytes, and restores them by name`() = runTest {
        val source = open()
        listOf("A", "B", "C").forEachIndexed { i, name -> source.category(i + 1L, name) }
        source.manga(7, url = "/s/7", source = 3, favorite = true)
        val sourceImages = images(source)
        sourceImages.setSeries(1, Manga.create().copy(id = 7, source = 3, url = "/s/7"))
        picture(sourceImages, "B", byteArrayOf(1, 2, 3))

        val repository = CategoryRepositoryImpl(source.database)
        val creator = CategoriesBackupCreator(
            GetCategories(repository),
            CategoryBackup(CategoryParents(source.db), sourceImages, mockk(relaxed = true)),
        )
        val serializer = BackupCategory.serializer()
        val backup = creator().map {
            ProtoBuf.decodeFromByteArray(serializer, ProtoBuf.encodeToByteArray(serializer, it))
        }
        backup.map { it.name to it.neiroImage?.url } shouldBe listOf("A" to "/s/7", "B" to null, "C" to null)
        backup[1].neiroImage!!.picture!!.toList() shouldBe listOf<Byte>(1, 2, 3)

        // The target has A already, with its own image: it keeps it. The series isn't in it yet
        val target = open()
        target.category(5, "A")
        val targetImages = images(target)
        targetImages.setAutomatic(5)
        picture(targetImages, "A", byteArrayOf(9))
        val targetRepository = CategoryRepositoryImpl(target.database)
        CategoriesRestorer(
            targetRepository,
            GetCategories(targetRepository),
            mockk(relaxed = true),
            CategoryBackup(CategoryParents(target.db), targetImages, mockk(relaxed = true)),
        )(backup)

        val ids = targetRepository.getAll().associate { it.name to it.id }
        val restored = targetImages.get()
        restored.keys shouldBe setOf(5L, ids.getValue("B"))
        val picture = restored.getValue(ids.getValue("B")) as ViewImage.Picture
        targetImages.file(picture.file).readBytes().toList() shouldBe listOf<Byte>(1, 2, 3)
        (restored.getValue(5L) as ViewImage.Picture).let { targetImages.file(it.file).readBytes().toList() } shouldBe
            listOf<Byte>(9)
    }

    @Test
    fun `a series restored before its series shows once it is in the library`() = runTest {
        val t = open()
        t.category(1, "A")
        val images = images(t)
        images.restore(listOf(BackupCategory("A", 0, 1, 0, neiroImage = BackupViewImage(source = 3, url = "/s/7"))))
        images.get() shouldBe mapOf(1L to ViewImage.Series(3, "/s/7"))
        t.manga(7, url = "/s/7", source = 3, favorite = true)
        images.get() shouldBe mapOf(1L to ViewImage.Series(3, "/s/7"))
        // Deleting the series takes the choice with it
        t.exec("DELETE FROM manga WHERE id = 7")
        images.get() shouldBe emptyMap()
    }

    @Test
    fun `deleting a category drops its image and its picture`() = runTest {
        val t = open()
        t.category(1, "A")
        t.category(2, "B")
        val images = images(t)
        picture(images, "A", byteArrayOf(1))
        picture(images, "B", byteArrayOf(2))
        val first = (images.get().getValue(1) as ViewImage.Picture).file

        CategoryRepositoryImpl(t.database).delete(1)
        images.get().keys shouldBe setOf(2L)
        // The next change sweeps the files no view uses
        images.setAutomatic(LibraryViews.ALL_ID)
        images.file(first).exists() shouldBe false
        images.file((images.get().getValue(2) as ViewImage.Picture).file).exists() shouldBe true

        // A picture replaced goes too
        val second = (images.get().getValue(2) as ViewImage.Picture).file
        images.setAutomatic(2)
        images.file(second).exists() shouldBe false
    }

    @Test
    fun `All's and the default category's images live in preferences, left out of backups`() = runTest {
        val t = open()
        t.category(1, "A")
        val images = images(t)
        images.setSeries(LibraryViews.ALL_ID, Manga.create().copy(source = 1, url = "/x"))
        images.setSeries(0, Manga.create().copy(source = 1, url = "/y"))
        images.get() shouldBe mapOf(
            LibraryViews.ALL_ID to ViewImage.Series(1, "/x"),
            0L to ViewImage.Series(1, "/y"),
        )
        val backups = listOf(BackupCategory("Default", 0, 0, 0), BackupCategory("A", 1, 1, 0))
        images.fillBackup(backups)
        backups.map { it.neiroImage } shouldBe listOf(null, null)

        images.setAutomatic(LibraryViews.ALL_ID)
        images.setAutomatic(0)
        images.get() shouldBe emptyMap()
    }

    @Test
    fun `a migrated series' views show the new series`() = runTest {
        val t = open()
        t.category(1, "A")
        t.category(2, "B")
        val images = images(t)
        val old = Manga.create().copy(source = 1, url = "/old")
        val other = Manga.create().copy(source = 1, url = "/other")
        images.setSeries(1, old)
        images.setSeries(2, other)
        images.setSeries(0, old)

        images.moveSeries(old, Manga.create().copy(source = 2, url = "/new"))
        images.get() shouldBe mapOf(
            1L to ViewImage.Series(2, "/new"),
            2L to ViewImage.Series(1, "/other"),
            0L to ViewImage.Series(2, "/new"),
        )
    }

    @Test
    fun `a sweep running with a restore keeps the restored pictures`() = runTest {
        val t = open()
        listOf("A", "B", "C", "D").forEachIndexed { i, name -> t.category(i + 1L, name) }
        val images = images(t)
        val backups = listOf("A", "B", "C", "D").map {
            BackupCategory(it, 0, 0, 0, neiroImage = BackupViewImage(picture = byteArrayOf(1)))
        }
        coroutineScope {
            launch { images.restore(backups) }
            // Each read sweeps; started alongside, it must not take a picture whose row is still to come
            repeat(20) { launch(Dispatchers.Default) { images.observe().first() } }
        }
        val stored = images.get().values.map { (it as ViewImage.Picture).file }
        stored.size shouldBe 4
        stored.forEach { images.file(it).exists() shouldBe true }
    }
}
