package neiro.setup

import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.extension.model.Extension
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import mihon.domain.extension.interactor.GetExtensionStores
import neiro.browse.BrowsePreferences
import neiro.downloads.DownloadedOnly
import neiro.downloads.SeriesFiles
import org.junit.jupiter.api.Test
import tachiyomi.domain.source.service.SourceManager

class MissingSourcesTest {
    /** The ids of the chapters the index of downloads has. */
    private val downloaded = MutableStateFlow(emptySet<Long>())
    private val installed = MutableStateFlow(emptyList<Extension.NotLoaded>())
    private val sources = MissingSources(
        extensions = mockk<ExtensionManager>(relaxed = true) {
            every { availableExtensionsFlow } returns MutableStateFlow(emptyList())
            every { notLoadedExtensionsFlow } returns installed
        },
        files = mockk<SeriesFiles> { every { changes } returns downloaded.map {} },
        downloads = mockk<DownloadedOnly> { coEvery { stored(any(), any()) } answers { downloaded.value } },
        getChapter = mockk(relaxed = true),
        getManga = mockk(relaxed = true),
        db = mockk(relaxed = true),
        permission = mockk(),
        sourceManager = mockk<SourceManager> { every { sources } returns flowOf(emptyList()) },
        stores = mockk<GetExtensionStores> { every { subscribe() } returns flowOf(listOf(mockk())) },
        browsePreferences = mockk<BrowsePreferences> {
            every { extensionSources() } returns flowOf(mapOf("off" to setOf(7L)))
        },
    )

    @Test
    fun `a chapter found on the phone later needs no source`() = runTest {
        val way = sources.wayTo(source = 1, mangaId = 1, chapterId = 5)
        var seen = false
        way.first {
            // Found only once it was said to be missing
            if (it == SourceWay.GET) {
                seen = true
                downloaded.value = setOf(5)
            }
            it == null
        }
        seen shouldBe true
    }

    @Test
    fun `a source he left out by its content warning isn't missing, one he doesn't trust is`() = runTest {
        sources.way(7) shouldBe SourceWay.GET
        installed.value = listOf(notLoaded(mockk<Extension.NotLoaded.Reason.Untrusted>()))
        sources.way(7) shouldBe SourceWay.GET
        installed.value = listOf(notLoaded(Extension.NotLoaded.Reason.Filtered))
        sources.way(7) shouldBe null
        sources.way(1) shouldBe SourceWay.GET
    }

    private suspend fun MissingSources.way(source: Long): SourceWay? = wayTo(source).first()

    private fun notLoaded(why: Extension.NotLoaded.Reason) = mockk<Extension.NotLoaded> {
        every { pkgName } returns "off"
        every { reason } returns why
    }
}
