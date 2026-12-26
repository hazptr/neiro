package neiro.library

import eu.kanade.tachiyomi.ui.library.LibraryViewModel.LibraryData
import eu.kanade.tachiyomi.ui.library.LibraryViewModel.State
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class LibraryEmptyTest {

    @Test
    fun `a library in which nothing was found isn't an empty one, also with the search just erased`() {
        val found = LibraryData(isInitialized = true, favorites = emptyList(), isLibraryEmpty = false)
        State(isLoading = false, searchQuery = "xyz", libraryData = found).isLibraryEmpty shouldBe false
        State(isLoading = false, searchQuery = null, libraryData = found).isLibraryEmpty shouldBe false
    }

    @Test
    fun `a library without series is empty`() {
        State(isLoading = false, libraryData = LibraryData(isInitialized = true)).isLibraryEmpty shouldBe true
    }
}
