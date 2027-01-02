package neiro.migrators

import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.UpdateStrategy
import eu.kanade.tachiyomi.source.online.HttpSource
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import neiro.downloads.FolderRef
import neiro.migration.DownloadFiles
import neiro.pill.PillMessages
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaRemoteUpdate
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.domain.source.service.SourceManager

class LibraryMergerTest {

    private val oldSource = mockk<Source> { every { id } returns 5 }
    private val target = mockk<Source> { every { id } returns 6 }

    private var manga = Manga.create().copy(
        id = 1,
        source = 5,
        url = "/a",
        title = "Orbit Tales",
        updateStrategy = UpdateStrategy.ONLY_FETCH_ONCE,
        memo = JsonObject(mapOf("key" to JsonPrimitive("value"))),
    )

    private var indexed = false
    private val updated = slot<MangaRemoteUpdate>()
    private val store = mockk<MigratorStore>(relaxed = true)
    private val messages = PillMessages()

    private val repository = mockk<MangaRepository>(relaxed = true) {
        coEvery { getMangaById(1) } answers { manga }
        coEvery { updateRemote(capture(updated)) } returns true
    }

    private val downloadFiles = mockk<DownloadFiles>(relaxed = true) {
        coEvery { awaitIndex() } answers { indexed = true }
    }

    private val downloadManager = mockk<DownloadManager>(relaxed = true) {
        every { getDownloadCount(any<Manga>()) } answers { if (indexed) 3 else 0 }
    }

    private val merger = LibraryMerger(
        store = store,
        mangaRepository = repository,
        getChaptersByMangaId = mockk(relaxed = true),
        chapterRepository = mockk(relaxed = true),
        getCategories = mockk(relaxed = true),
        getTracks = mockk(relaxed = true),
        trackRepository = mockk(relaxed = true),
        trackerManager = mockk(relaxed = true),
        sourceManager = mockk<SourceManager> {
            coEvery { getOrStub(5) } returns oldSource
            coEvery { getOrStub(6) } returns target
        },
        coverCache = mockk(relaxed = true),
        downloadManager = downloadManager,
        libraryPreferences = mockk(relaxed = true),
        downloadFiles = downloadFiles,
        folders = mockk { every { ref(any(), any()) } answers { FolderRef("${firstArg<Source>().id}", secondArg()) } },
        messages = messages,
        takesAlong = mockk(relaxed = true),
        autoTracking = mockk { coEvery { whileMoving(any(), any()) } coAnswers { secondArg<suspend () -> Unit>()() } },
        db = mockk(relaxed = true),
        context = mockk(relaxed = true),
    )

    private val moving = MigrationPlan(
        listOf(MergeGroup("/b", 1, moved = true, members = emptyList(), detailsFrom = 1)),
        emptySet(),
    )

    private fun offered(set: SManga.() -> Unit = {}) = SManga.create().apply {
        url = "/b"
        title = "Orbit Tales"
        update_strategy = manga.updateStrategy
        set()
    }

    @Test
    fun `an entry leaving its downloads in the old source's folder says so`() {
        runBlocking { merger.apply(moving, target, emptyMap()) }
        messages.messages.tryReceive().getOrNull()?.action shouldNotBe null
    }

    @Test
    fun `it says so too when a later step fails`() {
        coEvery { repository.updateRemote(any()) } throws IllegalStateException()
        shouldThrow<IllegalStateException> { runBlocking { merger.apply(moving, target, mapOf(1L to offered())) } }
        messages.messages.tryReceive().getOrNull() shouldNotBe null
    }

    @Test
    fun `one that fails holds up neither the others nor the queue, and is thrown`() {
        val asked = ArrayList<Long>()
        coEvery { repository.getMangaById(any()) } answers {
            manga.copy(id = firstArg())
        }
        coEvery { repository.updateRemote(any()) } answers {
            val id = firstArg<MangaRemoteUpdate>().id
            asked += id
            if (id == 1L) throw IllegalStateException("first")
            true
        }
        val groups = listOf(1L, 2L).map {
            MergeGroup("/b$it", it, moved = true, members = emptyList(), detailsFrom = it)
        }
        val target = mockk<HttpSource> { every { id } returns 6 }
        val error = shouldThrow<IllegalStateException> {
            runBlocking {
                merger.apply(MigrationPlan(groups, emptySet()), target, mapOf(1L to offered(), 2L to offered()))
            }
        }
        error.message shouldBe "first"
        asked shouldBe listOf(1L, 2L)
        coVerify { downloadManager.moveQueued(match { all -> all.map { it.id } == listOf(1L, 2L) }, target) }
    }

    @Test
    fun `an entry that only changes its url keeps its folder, and nothing is said`() {
        manga = manga.copy(source = 6)
        runBlocking { merger.apply(moving, target, emptyMap()) }
        messages.messages.tryReceive().getOrNull() shouldBe null
        coVerify(exactly = 0) { downloadFiles.awaitIndex() }
        coVerify { store.move(6, mapOf(1L to "/b")) }
    }

    @Test
    fun `a migrator that sets only the url and title keeps the update strategy and memo`() {
        runBlocking { merger.apply(moving, target, mapOf(1L to offered())) }
        updated.captured.updateStrategy shouldBe UpdateStrategy.ONLY_FETCH_ONCE
        updated.captured.memo shouldBe manga.memo
    }

    @Test
    fun `fetched details replace the update strategy and memo`() {
        val memo = JsonObject(mapOf("key" to JsonPrimitive("new")))
        val fetched = offered {
            initialized = true
            update_strategy = UpdateStrategy.ALWAYS_UPDATE
            this.memo = memo
        }
        runBlocking { merger.apply(moving, target, mapOf(1L to fetched)) }
        updated.captured.updateStrategy shouldBe UpdateStrategy.ALWAYS_UPDATE
        updated.captured.memo shouldBe memo
    }
}
