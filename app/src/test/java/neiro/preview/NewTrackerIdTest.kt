package neiro.preview

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.runBlocking
import neiro.track.AutoTracking
import neiro.track.SourceAsked
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaTracker
import kotlin.time.Instant

class NewTrackerIdTest {
    private val auto = mockk<AutoTracking>(relaxed = true)
    private val sourceAsked = mockk<SourceAsked>(relaxed = true)

    private fun update(
        before: Map<MangaTracker, String>,
        after: Map<MangaTracker, String>,
        isInLibrary: Boolean = true,
    ) {
        val manga = Manga.create().copy(
            id = 1,
            favoriteAt = Instant.fromEpochSeconds(1).takeIf { isInLibrary },
            trackers = before,
        )
        val hooks = PreviewSourceHooks(
            mangaRepository = mockk { coEvery { getMangaById(1) } returns manga.copy(trackers = after) },
            setMangaViewerFlags = mockk(relaxed = true),
            relatedTitles = mockk(relaxed = true),
            updates = mockk(relaxed = true),
            discover = mockk(relaxed = true),
            autoTracking = lazyOf(auto),
            sourceAsked = sourceAsked,
        )
        runBlocking { hooks.onUpdate(manga, mockk { every { related } returns null }, chapters = true) }
    }

    private fun told(times: Int) = verify(exactly = times) { auto.onNewId(1) }

    @Test
    fun `an id that is new or another is told, for series in the library`() {
        val aniList = mapOf(MangaTracker.AniList to "5")
        update(aniList, aniList)
        update(aniList, emptyMap())
        update(emptyMap(), aniList, isInLibrary = false)
        told(0)
        update(emptyMap(), aniList)
        told(1)
        update(aniList, aniList + (MangaTracker.MyAnimeList to "6"))
        told(2)
        update(aniList, mapOf(MangaTracker.AniList to "7"))
        told(3)
    }

    @Test
    fun `a series whose details came without an id is kept as asked, in the library or not`() {
        val aniList = mapOf(MangaTracker.AniList to "5")
        update(emptyMap(), aniList)
        coVerify(exactly = 0) { sourceAsked.add(any()) }
        update(emptyMap(), emptyMap())
        update(emptyMap(), emptyMap(), isInLibrary = false)
        coVerify(exactly = 2) { sourceAsked.add(1) }
    }
}
