package neiro.match

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import neiro.db.TestDatabase
import neiro.series.FakeSharedPreferences
import neiro.series.SeriesSettings
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.Manga

class MatchDismissalsTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val database = TestDatabase()
    private val series = Manga.create().copy(id = 1, source = 7L, url = "/series/1")
    private val other = Manga.create().copy(id = 2, source = 7L, url = "/series/2")

    init {
        runBlocking {
            database.manga(series.id, url = series.url, source = series.source)
            database.manga(other.id, url = other.url, source = other.source)
        }
    }

    @AfterEach
    fun tearDown() {
        scope.cancel()
        database.close()
    }

    private fun settings() = SeriesSettings(database.db, FakeSharedPreferences(), scope, { false })

    @Test
    fun `a closed chip stays hidden until a later migration brings new unmatched rows`() {
        val settings = settings()
        val dismissals = MatchDismissals(settings)
        val rows = listOf(101L, 102L, 105L)
        MatchDismissals.shown(rows, dismissals.dismissedUpTo(series).get()) shouldBe true

        dismissals.dismiss(series, rows)
        MatchDismissals.shown(rows, dismissals.dismissedUpTo(series).get()) shouldBe false
        // Some rows matched since: still hidden
        MatchDismissals.shown(listOf(102L), dismissals.dismissedUpTo(series).get()) shouldBe false
        // Per series: another series' chip is untouched
        MatchDismissals.shown(listOf(3L), dismissals.dismissedUpTo(other).get()) shouldBe true

        // A later migration adds rows, with newer ids: the chip is back, the old rows with it
        val later = rows + listOf(240L, 241L)
        MatchDismissals.shown(later, dismissals.dismissedUpTo(series).get()) shouldBe true

        // Kept in the series settings table: read again after a restart
        runBlocking { settings.flush() }
        val reopened = MatchDismissals(settings())
        MatchDismissals.shown(rows, reopened.dismissedUpTo(series).get()) shouldBe false
        MatchDismissals.shown(later, reopened.dismissedUpTo(series).get()) shouldBe true
        runBlocking {
            database.rows("SELECT name, value FROM neiro_series_setting WHERE url = '/series/1'", 2)
        } shouldBe listOf(listOf(SeriesSettings.UNMATCHED_DISMISSED, "105"))
    }
}
