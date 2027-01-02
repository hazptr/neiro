package neiro.history

import eu.kanade.presentation.history.HistoryUiModel
import io.kotest.matchers.shouldBe
import mihon.core.common.MangaOrdinal
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.TriState
import tachiyomi.domain.history.model.HistoryWithRelations
import tachiyomi.domain.manga.model.MangaCover
import tachiyomi.i18n.MR
import kotlin.time.Instant

class AskedTest {

    private fun read(id: Long, title: String, inLibrary: Boolean) = HistoryUiModel.Item(
        HistoryWithRelations(
            id = id * 10,
            chapterId = id * 100,
            mangaId = id,
            title = title,
            chapterNumber = MangaOrdinal("1"),
            readAt = Instant.fromEpochMilliseconds(1_000 - id),
            readDuration = 0,
            coverData = MangaCover(id, 1, inLibrary, null, null),
        ),
    )

    private val history = listOf(
        read(4, "Granite Heart Rally", inLibrary = false),
        read(2, "Тихий Маяк", inLibrary = true),
        read(7, "The Paper Ferry", inLibrary = true),
        read(1, "Harbour of Paper Moons", inLibrary = false),
        read(3, "ΟΔΥΣΣΕΙΑ των Νησιών", inLibrary = true),
    )
    private val unread = setOf(4L, 7L, 3L)
    private val downloaded = setOf(7L, 1L)

    private fun find(asked: Asked) = asked.find(history, unread, downloaded)
    private val Found.ids get() = shown.map { it.item.mangaId }
    private fun tapped(vararg words: FindWord) = words.fold(Asked()) { asked, word -> asked.tap(word) }

    @Test
    fun `without a question everything read is there, the last read first`() {
        find(Asked()).ids shouldBe listOf(4L, 2L, 7L, 1L, 3L)
        find(Asked()).hidden shouldBe 0
    }

    @Test
    fun `a word turns into its opposite, then off`() {
        val library = FindWord.NOT_IN_LIBRARY
        var asked = Asked()
        library.label(asked.state(library)) shouldBe MR.strings.neiro_explorer_not_in_library
        asked = asked.tap(library)
        library.label(asked.state(library)) shouldBe MR.strings.neiro_explorer_not_in_library
        asked = asked.tap(library)
        library.label(asked.state(library)) shouldBe MR.strings.in_library
        asked = asked.tap(library)
        asked.state(library) shouldBe TriState.DISABLED
        asked shouldBe Asked()
    }

    @Test
    fun `each word shows its own and its opposite the others`() {
        val shows = mapOf(
            FindWord.NOT_IN_LIBRARY to listOf(4L, 1L),
            FindWord.UNREAD to listOf(4L, 7L, 3L),
            FindWord.DOWNLOADED to listOf(7L, 1L),
        )
        shows.forEach { (word, ids) ->
            find(tapped(word)).ids shouldBe ids
            find(tapped(word)).hidden shouldBe 5 - ids.size
            find(tapped(word, word)).ids shouldBe history.map { it.item.mangaId } - ids.toSet()
            find(tapped(word, word)).hidden shouldBe ids.size
        }
    }

    @Test
    fun `words go together`() {
        val inLibrary = arrayOf(FindWord.NOT_IN_LIBRARY, FindWord.NOT_IN_LIBRARY)
        find(tapped(*inLibrary, FindWord.UNREAD)).ids shouldBe listOf(7L, 3L)
        find(tapped(*inLibrary, FindWord.UNREAD, FindWord.DOWNLOADED)).ids shouldBe listOf(7L)
        find(tapped(FindWord.NOT_IN_LIBRARY, FindWord.UNREAD, FindWord.DOWNLOADED)).run {
            ids shouldBe emptyList()
            hidden shouldBe 5
        }
    }

    @Test
    fun `titles are found in any case and script`() {
        find(Asked(" paper ")).ids shouldBe listOf(7L, 1L)
        find(Asked("тихий мАЯК")).ids shouldBe listOf(2L)
        find(Asked("οδυσσεια")).ids shouldBe listOf(3L)
        find(Asked("nothing")).ids shouldBe emptyList()
    }

    @Test
    fun `only what the words leave out is hidden`() {
        val asked = tapped(FindWord.NOT_IN_LIBRARY).copy(query = "paper")
        find(asked).ids shouldBe listOf(1L)
        find(asked).hidden shouldBe 1
        find(asked.copy(query = "nothing")).run {
            hidden shouldBe 0
            isAnythingRead shouldBe true
        }
        asked.find(emptyList(), emptySet(), emptySet()).isAnythingRead shouldBe false
    }

    @Test
    fun `a series the user gave another title is found by both`() {
        val item = read(9, "Lamp Road", inLibrary = true).item.copy(sourceTitle = "Lantern Road")
        for (words in listOf("lamp", "lantern")) {
            Asked(words).find(listOf(HistoryUiModel.Item(item)), unread, downloaded).ids shouldBe listOf(9L)
        }
    }
}
