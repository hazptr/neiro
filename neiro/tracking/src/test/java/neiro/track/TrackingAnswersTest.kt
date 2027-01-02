package neiro.track

import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import neiro.series.FakeSharedPreferences
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.core.common.preference.Preference
import kotlin.properties.Delegates

class TrackingAnswersTest {

    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val store = AndroidPreferenceStore(FakeSharedPreferences())

    // 6 links by itself
    private val trackers = listOf(2L, 1L, 3L, 6L).map { FakeTracker(it) }
    private val said = TrackingAnswers(store, Logins(trackers, mockk(relaxed = true), store, scope))
    private var loggedIn: List<Long> by Delegates.observable(emptyList()) { _, _, now ->
        trackers.forEach { it.logIn(if (it.id in now) 1 else 0) }
    }

    @BeforeEach
    fun setUp() {
        loggedIn = listOf(2, 1, 6)
    }

    @AfterEach
    fun tearDown() = scope.cancel()

    private fun open() = runBlocking { said.open.first() }

    private fun matches() = runBlocking { said.matches.first() }

    private fun carry(start: String? = null, match: Boolean? = null) {
        start?.let { store.getString("pref_neiro_start_tracking", "").set(it) }
        match?.let { store.getBoolean("pref_neiro_match_trackers", false).set(it) }
        if (TrackingAnswers.hasOld(store)) said.carryOld()
        TrackingAnswers.hasOld(store).shouldBeFalse()
    }

    @Test
    fun `each question is asked until it is answered, and the library's again for a new tracker`() {
        open() shouldBe TrackingAnswers.Questions(listOf(2, 1), asksMangaBaka = true)
        matches() shouldBe null
        said.setMangaBaka(false)
        matches() shouldBe false
        open() shouldBe TrackingAnswers.Questions(listOf(2, 1), asksMangaBaka = false)
        said.setLibrary(listOf(2), true)
        said.setLibrary(listOf(1), false)
        open().isAny.shouldBeFalse()
        said.trackedOn() shouldBe setOf(2L)

        loggedIn = listOf(2, 1, 3)
        open() shouldBe TrackingAnswers.Questions(listOf(3), asksMangaBaka = false)
        // Logged out and in again
        loggedIn = listOf(1)
        open().isAny.shouldBeFalse()
    }

    @Test
    fun `each series is asked about for the trackers he said no to, and by its name for those he ticked too`() {
        said.setLibrary(listOf(2), true)
        said.askedAbout(isTrackedToo = false) shouldBe emptySet()
        said.askedAbout(isTrackedToo = true) shouldBe setOf(2L)
        said.setLibrary(listOf(1), false)
        said.askedAbout(isTrackedToo = false) shouldBe setOf(1L)
        said.askedAbout(isTrackedToo = true) shouldBe setOf(2L, 1L)
        said.notTracked() shouldBe TrackingAnswers.Questions(listOf(1), asksMangaBaka = false)
        said.asksToTrack.set(false)
        said.askedAbout(isTrackedToo = true) shouldBe emptySet()
    }

    @Test
    fun `without a tracker to ask about nothing is asked`() {
        loggedIn = listOf(6)
        open().isAny.shouldBeFalse()
    }

    @Test
    fun `automatic and matching were a yes to both`() {
        carry("AUTOMATIC", match = true)
        said.trackedOn() shouldBe setOf(2L, 1L)
        matches() shouldBe true
        open().isAny.shouldBeFalse()
        said.asksToTrack.get().shouldBeTrue()
        said.askedAbout(isTrackedToo = false) shouldBe emptySet()
    }

    @Test
    fun `asking and never were a no to the library, never one to matching too`() {
        carry("ASK")
        said.trackedOn() shouldBe emptySet()
        open() shouldBe TrackingAnswers.Questions(emptyList(), asksMangaBaka = true)
        said.askedAbout(isTrackedToo = false) shouldBe setOf(2L, 1L)
        carry("OFF", match = true)
        // Off never asked, and doesn't now
        said.asksToTrack.get().shouldBeFalse()
        said.askedAbout(isTrackedToo = true) shouldBe emptySet()
        matches() shouldBe false
        open().isAny.shouldBeFalse()
    }

    @Test
    fun `what the last version found and was at is deleted, and nothing else`() {
        fun kept(name: String) = store.getString(Preference.appStateKey(name), "")
        val names = listOf("neiro_tracking_matches", "neiro_tracking_library", "neiro_metadata_refresh") +
            listOf("neiro_metadata_refresh_failed", "neiro_tracking_waiting")
        names.forEach { kept(it).set("{}") }
        TrackingAnswers.deleteOld(store)
        names.filter { kept(it).isSet() } shouldBe listOf("neiro_tracking_waiting")
    }

    @Test
    fun `settings nobody touched leave both to be asked`() {
        carry()
        said.asksToTrack.get().shouldBeTrue()
        open() shouldBe TrackingAnswers.Questions(listOf(2, 1), asksMangaBaka = true)
        carry(match = true)
        open() shouldBe TrackingAnswers.Questions(listOf(2, 1), asksMangaBaka = false)
        matches() shouldBe true
    }
}
