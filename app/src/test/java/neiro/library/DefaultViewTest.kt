package neiro.library

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import neiro.db.TestDatabase
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test

class DefaultViewTest {

    private val test = TestDatabase()

    @AfterEach
    fun close() = test.close()

    @Test
    fun `the default category is a view while a series that shows is in it`() = runBlocking<Unit> {
        suspend fun isUsed(vararg hidden: Long) = LibraryViews.isDefaultUsed(test.db, hidden.toSet())
        test.category(5)
        test.manga(1, favorite = true)
        test.exec("INSERT INTO manga_category(manga_id, category_id) VALUES (1, 5)")
        // Not in the library
        test.manga(2)
        isUsed() shouldBe false
        test.manga(3, favorite = true)
        isUsed() shouldBe true
        isUsed(3) shouldBe false
        test.exec("INSERT INTO manga_category(manga_id, category_id) VALUES (1, 0)")
        isUsed(3) shouldBe true
    }
}
