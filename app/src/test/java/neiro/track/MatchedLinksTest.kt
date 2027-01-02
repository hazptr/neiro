package neiro.track

import io.kotest.matchers.shouldBe
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import neiro.db.TestDatabase
import neiro.series.FakeSharedPreferences
import neiro.series.SeriesSettings
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.Manga

/** How many series MangaBaka matched, over the app's own tables. */
class MatchedLinksTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val base = TestDatabase()
    private val settings = SeriesSettings(base.db, FakeSharedPreferences(), scope, { false })
    private val links = Tracking(
        base.db,
        base.edits,
        settings,
        mockk(relaxed = true),
        emptyList(),
        scope,
    ).matched

    @AfterEach
    fun tearDown() {
        scope.cancel()
        base.close()
    }

    private suspend fun link(mangaId: Long, tracker: Long, remoteId: Long) = base.exec(
        """
        INSERT INTO manga_track(manga_id, tracker_id, remote_id, remote_url, title, last_chapter_read, total_chapters,
            status, score)
        VALUES (?, ?, ?, '', '', 0, 0, 0, 0)
        """.trimIndent(),
        mangaId,
        tracker,
        remoteId,
    )

    private suspend fun count(): Int = links.count.first()

    private fun manga(id: Long) = Manga.create().copy(id = id, source = 1, url = "/m/$id")

    @Test
    fun `a series counts once, as long as a matched link of it is there`() = runBlocking<Unit> {
        (1L..3L).forEach { base.manga(it) }
        link(1, 2, 5)
        link(1, 1, 6)
        link(2, 2, 7)
        link(3, 2, 8)
        count() shouldBe 0

        links.add(manga(1), 2, 5)
        links.add(manga(1), 1, 6)
        links.add(manga(2), 2, 7)
        count() shouldBe 2

        // Another entry was picked in Mihon's sheet
        base.exec("UPDATE manga_track SET remote_id = 9 WHERE manga_id = 2")
        count() shouldBe 1
        base.exec("DELETE FROM manga_track WHERE manga_id = 1 AND tracker_id = 2")
        count() shouldBe 1
        links.remove(manga(1), setOf(1))
        count() shouldBe 0
    }
}
