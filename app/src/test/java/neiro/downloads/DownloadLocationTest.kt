package neiro.downloads

import com.hippo.unifile.UniFile
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.core.common.preference.Preference
import tachiyomi.domain.download.service.DownloadPreferences
import tachiyomi.domain.storage.service.StorageManager

class DownloadLocationTest {

    private var notified = 0

    init {
        DownloadLocation.notify = { notified++ }
    }

    @AfterEach
    fun tearDown() {
        DownloadLocation.granted = { true }
        DownloadLocation.cancelled()
    }

    @Test
    fun `an unset location, a file path, is a location only with all-files access`() {
        val default = "file:///storage/emulated/0/Neiro"
        DownloadLocation.granted(default, allFiles = { false }, isHeld = { true }) shouldBe false
        DownloadLocation.granted(default, allFiles = { true }, isHeld = { false }) shouldBe true
    }

    @Test
    fun `a picked folder is a location until its grant is taken away`() {
        val picked = "content://com.android.externalstorage.documents/tree/primary%3ANeiro"
        DownloadLocation.granted(picked, allFiles = { false }, isHeld = { true }) shouldBe true
        DownloadLocation.granted(picked, allFiles = { true }, isHeld = { false }) shouldBe false
    }

    @Test
    fun `without a granted location there is no downloads folder, even one the storage hands out`() {
        val storage = mockk<StorageManager> { every { getDownloadsDirectory() } returns mockk<UniFile>() }
        DownloadLocation.granted = { false }
        DownloadLocation.root(storage) shouldBe null
        DownloadLocation.granted = { true }
        (DownloadLocation.root(storage) != null) shouldBe true
    }

    @Test
    fun `the kept rows' storage check reads no folder without a granted location`() {
        val fake = FakeDownloads()
        NotOnSource.graph = { fake.graph(mockk()) }
        try {
            DownloadLocation.granted = { false }
            NotOnSource.downloadsRootReadable() shouldBe false
            DownloadLocation.granted = { true }
            NotOnSource.downloadsRootReadable() shouldBe true
        } finally {
            NotOnSource.graph = { error("no app in tests") }
        }
    }

    @Test
    fun `downloads start only with a location, else the prompt is asked for, by notification with no screen`() {
        DownloadLocation.granted = { true }
        DownloadLocation.holdsBack() shouldBe false
        DownloadLocation.asking.value shouldBe false

        DownloadLocation.granted = { false }
        DownloadLocation.holdsBack() shouldBe true
        DownloadLocation.asking.value shouldBe true
        notified shouldBe 1

        DownloadLocation.cancelled()
        DownloadLocation.shown(true)
        try {
            DownloadLocation.holdsBack() shouldBe true
            DownloadLocation.asking.value shouldBe true
            notified shouldBe 1
        } finally {
            DownloadLocation.shown(false)
        }
    }

    @Test
    fun `a restored backup asks for a folder when its settings download chapters by themselves`() {
        val store = InMemoryPreferenceStore()
        val preferences = DownloadPreferences(store)
        val asked = MutableStateFlow(false)
        val later = mockk<Preference<Boolean>> { every { set(any()) } answers { asked.value = firstArg() } }
        val before = DownloadLocation.graph
        DownloadLocation.graph = {
            mockk {
                every { downloadPreferences } returns preferences
                every { preferenceStore } returns mockk { every { getBoolean(any(), any()) } returns later }
            }
        }
        try {
            DownloadLocation.granted = { false }
            DownloadLocation.onRestored()
            asked.value shouldBe false

            preferences.downloadNewChapters.set(true)
            DownloadLocation.granted = { true }
            DownloadLocation.onRestored()
            asked.value shouldBe false

            DownloadLocation.granted = { false }
            DownloadLocation.onRestored()
            asked.value shouldBe true
        } finally {
            DownloadLocation.graph = before
        }
    }
}
