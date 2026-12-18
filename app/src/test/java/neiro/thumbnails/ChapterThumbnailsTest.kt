package neiro.thumbnails

import eu.kanade.tachiyomi.data.coil.ChapterThumbnailImage
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.domain.chapter.model.ChapterThumbnail
import tachiyomi.domain.manga.interactor.GetFavorites
import tachiyomi.domain.manga.model.Manga

class ChapterThumbnailsTest {

    @Test
    fun `a title without a choice follows the default`() {
        ChapterThumbnails.shown("", default = true) shouldBe true
        ChapterThumbnails.shown("", default = false) shouldBe false
        ChapterThumbnails.shown("unknown", default = true) shouldBe true
    }

    @Test
    fun `a title's own choice wins over the default`() {
        ChapterThumbnails.shown(ChapterThumbnails.HIDDEN, default = true) shouldBe false
        ChapterThumbnails.shown(ChapterThumbnails.SHOWN, default = false) shouldBe true
    }

    @Test
    fun `a choice equal to the default is not kept`() {
        ChapterThumbnails.choiceFor(shown = true, default = true) shouldBe ""
        ChapterThumbnails.choiceFor(shown = false, default = false) shouldBe ""
        ChapterThumbnails.choiceFor(shown = false, default = true) shouldBe ChapterThumbnails.HIDDEN
        ChapterThumbnails.choiceFor(shown = true, default = false) shouldBe ChapterThumbnails.SHOWN
    }

    @Test
    fun `only chapters with a thumbnail get an image, and only while shown`() {
        val thumbnail = ChapterThumbnail("https://example.test/c1.jpg", 0.7)
        ChapterThumbnails.image(3L, thumbnail, shown = true) shouldBe
            ChapterThumbnailImage(3L, "https://example.test/c1.jpg")
        ChapterThumbnails.image(3L, thumbnail, shown = false) shouldBe null
        ChapterThumbnails.image(3L, null, shown = true) shouldBe null
    }

    private val inLibrary = manga(1)
    private val hiddenInLibrary = manga(2)
    private val browsed = manga(3)
    private val hiddenBrowsed = manga(4)
    private val current = manga(5)

    /** The library: [inLibrary] has no choice, [hiddenInLibrary] and [hiddenBrowsed] hid theirs, default on. */
    private fun preferences(): ChapterThumbnailPreferences {
        val getFavorites = mockk<GetFavorites> { coEvery { await() } returns listOf(inLibrary, hiddenInLibrary) }
        return ChapterThumbnailPreferences(FakePreferenceStore(), getFavorites).apply {
            setShown(hiddenInLibrary, false)
            setShown(hiddenBrowsed, false)
        }
    }

    private fun ChapterThumbnailPreferences.shownByTitle() =
        listOf(inLibrary, hiddenInLibrary, browsed, hiddenBrowsed, current).map(::isShown)

    @Test
    fun `a choice equal to the default is not stored`() {
        val preferences = preferences()
        preferences.title(hiddenInLibrary).get() shouldBe ChapterThumbnails.HIDDEN
        preferences.setShown(hiddenInLibrary, true)
        preferences.title(hiddenInLibrary).isSet() shouldBe false
    }

    @Test
    fun `set as default without apply to existing keeps library titles as they are`() = runTest {
        val preferences = preferences()
        preferences.setShown(current, false)
        preferences.setAsDefault(current, applyToExisting = false)

        preferences.shownByDefault.get() shouldBe false
        // Library titles keep showing what they did; browsed titles without a choice follow the new default
        preferences.shownByTitle() shouldBe listOf(true, false, false, false, false)
        preferences.title(inLibrary).get() shouldBe ChapterThumbnails.SHOWN
        // Choices now equal to the default and the title's own choice aren't stored
        preferences.title(hiddenInLibrary).isSet() shouldBe false
        preferences.title(hiddenBrowsed).isSet() shouldBe false
        preferences.title(current).isSet() shouldBe false
    }

    @Test
    fun `set as default with apply to existing makes library titles follow it`() = runTest {
        val preferences = preferences()
        preferences.setAsDefault(current, applyToExisting = true)

        preferences.shownByDefault.get() shouldBe true
        // The library's choice goes; a browsed title's choice stays
        preferences.shownByTitle() shouldBe listOf(true, true, true, false, true)
        preferences.title(hiddenInLibrary).isSet() shouldBe false
        preferences.title(hiddenBrowsed).get() shouldBe ChapterThumbnails.HIDDEN
    }

    @Test
    fun `set as default to off with apply to existing turns the library off`() = runTest {
        val preferences = preferences()
        preferences.setShown(current, false)
        preferences.setAsDefault(current, applyToExisting = true)

        preferences.shownByTitle() shouldBe listOf(false, false, false, false, false)
        preferences.title(inLibrary).isSet() shouldBe false
    }

    @Test
    fun `set as default with an unchanged default pins nothing`() = runTest {
        val preferences = preferences()
        preferences.setAsDefault(current, applyToExisting = false)

        preferences.shownByTitle() shouldBe listOf(true, false, true, false, true)
        preferences.title(inLibrary).isSet() shouldBe false
    }

    @Test
    fun `reset makes the title follow the default`() {
        val preferences = preferences()
        preferences.reset(hiddenInLibrary)
        preferences.isShown(hiddenInLibrary) shouldBe true
    }

    private fun manga(id: Long) =
        Manga.create().copy(id = id, source = 7L, url = "/series/$id")
}

/** A preference store that keeps what is set (Mihon's in-memory one hands out detached copies). */
private class FakePreferenceStore : PreferenceStore {
    private val values = mutableMapOf<String, MutableStateFlow<Any?>>()

    private fun <T> preference(key: String, defaultValue: T): Preference<T> = object : Preference<T> {
        private val data = values.getOrPut(key) { MutableStateFlow(null) }

        override fun key() = key

        @Suppress("UNCHECKED_CAST")
        override fun get(): T = data.value as T? ?: defaultValue

        override fun set(value: T) {
            data.value = value
        }

        override fun isSet() = data.value != null

        override fun delete() {
            data.value = null
        }

        override fun defaultValue() = defaultValue

        @Suppress("UNCHECKED_CAST")
        override fun changes(): Flow<T> = data.map { it as T? ?: defaultValue }

        override fun stateIn(scope: CoroutineScope): StateFlow<T> =
            changes().stateIn(scope, SharingStarted.Eagerly, get())
    }

    override fun getString(key: String, defaultValue: String) = preference(key, defaultValue)
    override fun getLong(key: String, defaultValue: Long) = preference(key, defaultValue)
    override fun getInt(key: String, defaultValue: Int) = preference(key, defaultValue)
    override fun getFloat(key: String, defaultValue: Float) = preference(key, defaultValue)
    override fun getBoolean(key: String, defaultValue: Boolean) = preference(key, defaultValue)
    override fun getStringSet(key: String, defaultValue: Set<String>) = preference(key, defaultValue)

    override fun <T> getObjectFromString(
        key: String,
        defaultValue: T,
        serializer: (T) -> String,
        deserializer: (String) -> T,
    ) = preference(key, defaultValue)

    override fun <T> getObjectFromInt(
        key: String,
        defaultValue: T,
        serializer: (T) -> Int,
        deserializer: (Int) -> T,
    ) = preference(key, defaultValue)

    override fun <T> getObjectSetFromStringSet(
        key: String,
        defaultValue: Set<T>,
        serializer: (T) -> String,
        deserializer: (String) -> T?,
    ) = preference(key, defaultValue)

    override fun getAll(): Map<String, *> = values.filterValues { it.value != null }.mapValues { it.value.value }
}
