package neiro.track

import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import neiro.series.FakeSharedPreferences
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.Preference
import tachiyomi.domain.manga.model.MangaTracker.AniList
import tachiyomi.domain.manga.model.MangaTracker.MangaBaka
import kotlin.time.Clock

/** A scan that Next 22 left half way, read by this version: `scan-next-22.json` has its preferences and tables. */
class StoredScanTest {

    @Serializable
    private class Stored(val preferences: Map<String, String>, val tables: Map<String, List<List<String?>>>)

    private val stored = Json.decodeFromString<Stored>(
        checkNotNull(javaClass.getResource("scan-next-22.json")).readText(),
    )

    private fun world() = TrackingWorld(
        Dispatchers.Unconfined,
        FakeSharedPreferences(
            stored.preferences.mapValues { (_, value) ->
                value.toBooleanStrictOrNull() ?: value
            },
            tellsAtOnce = true,
        ),
    )

    private suspend fun TrackingWorld.load() {
        loggedIn.value = listOf(aniList, mal)
        has(*Array(7) { manga(it + 1L) })
        links.value = listOf(link(1, 2, 11), link(2, 2, 12))
        storeLinks()
        stored.tables.forEach { (table, rows) ->
            // What is older than 30 days is gone
            val dated = if (table ==
                "neiro_scan_series"
            ) {
                rows
            } else {
                rows.map { it.dropLast(1) + "${it.last()!!.toLong() + AGE}" }
            }
            dated.forEach { sql("INSERT INTO $table VALUES (${it.joinToString { "?" }})", *it.toTypedArray()) }
        }
        reopen()
    }

    @Test
    fun `picks of 0_21_3_50 and Next 26 are for the series that has the library id at the first start`() =
        runBlocking<Unit> {
            // Both wrote the same
            val picks = """{"1":[{"trackerId":2,"id":"9","isMatched":true}],"2":[{"trackerId":2,"id":"8"}]}"""
            val preferences = mapOf(Preference.appStateKey("neiro_tracking_picked") to picks)
            TrackingWorld(Dispatchers.Unconfined, FakeSharedPreferences(preferences, tellsAtOnce = true)).use { world ->
                world.has(world.manga(1), world.manga(2))
                world.auto.dropStrays()
                // Cleared from the database, and the next series got its id
                world.has(world.manga(1).copy(url = "/another"))
                val _ = world.work()
                world.linked(1) shouldBe emptyMap()
                world.linked(2) shouldBe mapOf(2L to 8L)
            }
        }

    @Test
    fun `it goes on where it was, with what it found, its doors and his choices`() = runBlocking<Unit> {
        world().use { world ->
            world.load()
            world.scan.state.first() shouldBe ScanState.Running(6, 7)
            val results = world.scan.results.first()
            results.isOpen.shouldBeTrue()
            results.tracked.map { it.series.id } shouldContainExactly listOf(2, 1)
            results.ready.map { it.series.id to it.trackerIds } shouldContainExactly
                listOf(7L to listOf(1L), 6L to listOf(1L), 2L to listOf(1L))
            results.toCheck.single().run { series.id to match.ids } shouldBe
                (4L to mapOf(MangaBaka to "9", AniList to "14"))
            results.picked.single().run { series.id to picks } shouldBe
                (5L to listOf(Pick(1, "25", isInLibrary = true, isKept = true)))
            results.doors shouldBe mapOf(3L to SELECTED_AT, 7L to CATEGORY_AT)
            world.choices.now.value shouldBe ReadyChoices.Choices(mapOf(6L to false), TrackTo(off = setOf(3)))

            suspend fun scopes(at: Long) = world.scan.view(TrackDoor(TrackScope.Library, at)).first()!!.scopes
            scopes(SELECTED_AT) shouldBe listOf(TrackScope.Selection(listOf(3)))
            scopes(CATEGORY_AT) shouldBe listOf(TrackScope.Category(1))
        }
    }

    private companion object {
        const val SELECTED_AT = 1798852782773
        const val CATEGORY_AT = 1798852782751

        /** As if it had been left just now. */
        val AGE = Clock.System.now().toEpochMilliseconds() - SELECTED_AT
    }
}
