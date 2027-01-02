package neiro.track

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.runBlocking
import neiro.db.TestDatabase
import neiro.series.FakeSharedPreferences
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.core.common.preference.Preference

/** Which of his logins is lost, over the app's own table of links. */
class LoginsTest {

    private val base = TestDatabase(Dispatchers.Unconfined)
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val stored = HashMap<String, Any>()
    private val aniList = FakeTracker(2, "AniList")
    private val kitsu = FakeTracker(3, "Kitsu")

    // It links by itself
    private val komga = FakeTracker(6, "Komga")
    private val logins by lazy { opened(FakeSharedPreferences(stored, tellsAtOnce = true)) }

    private fun opened(preferences: FakeSharedPreferences) =
        Logins(listOf(aniList, kitsu, komga), base.db, AndroidPreferenceStore(preferences), scope)

    @AfterEach
    fun tearDown() {
        scope.cancel()
        base.close()
    }

    private suspend fun has(vararg trackers: FakeTracker, inLibrary: Boolean = true) {
        base.manga(1, favorite = inLibrary)
        trackers.forEach {
            base.exec(
                """
                INSERT INTO manga_track(manga_id, tracker_id, remote_id, remote_url, title, last_read_chapter,
                    total_chapters, last_read_volume, total_volumes, status, score, private)
                VALUES (1, ?, 5, '', '', 0, 0, 0, 0, 0, 0, 0)
                """,
                it.id,
            )
        }
    }

    private fun Logins.lostNow() = runBlocking { lost.first().map { it.name } }

    private fun Logins.awaitedNow() = runBlocking { awaited.first() }

    @Test
    fun `a login that didn't come along with a restore is lost until he logs in, by name`() = runBlocking<Unit> {
        has(aniList, kitsu, komga)
        logins.lostNow() shouldContainExactly listOf("AniList", "Kitsu")
        aniList.logIn(7)
        logins.lostNow() shouldContainExactly listOf("Kitsu")
        logins.all().map { it.name } shouldContainExactly listOf("AniList")
    }

    @Test
    fun `without a series on it none is missed`() = runBlocking<Unit> {
        logins.lostNow().shouldBeEmpty()
        has(aniList, inLibrary = false)
        logins.lostNow().shouldBeEmpty()
    }

    @Test
    fun `one that is turned down is lost though the app takes him for logged in, until there is another`() {
        aniList.logIn(7)
        logins.isGood(2) shouldBe true
        logins.turnedDown(2, login = 7)
        logins.isIn(2) shouldBe true
        logins.isGood(2) shouldBe false
        logins.lostNow() shouldContainExactly listOf("AniList")
        // Whether the library waits for it or not
        logins.waitFor(listOf(2))
        logins.waitsNoMore(setOf(2))
        logins.lostNow() shouldContainExactly listOf("AniList")

        val renewed = ArrayList<Set<Long>>()
        val _ = logins.renewed.onEach {
            renewed += it
            logins.goesOn(it)
        }.launchIn(scope)
        // The same one again
        aniList.logIn(7)
        renewed.shouldBeEmpty()
        aniList.logIn(8)
        renewed shouldContainExactly listOf(setOf(2L))
        logins.lostNow().shouldBeEmpty()
        logins.triesAgain()
        logins.isGood(2) shouldBe true
    }

    @Test
    fun `taken again the same login isn't lost, and the library goes on`() {
        aniList.logIn(7)
        logins.turnedDown(2, login = 7)
        logins.waitFor(listOf(2))
        logins.taken(2)
        runBlocking { logins.renewed.first() } shouldBe setOf(2L)
        logins.goesOn(setOf(2))
        logins.lostNow().shouldBeEmpty()
        logins.isGood(2) shouldBe true
    }

    @Test
    fun `one he logged out of himself isn't lost, and is again when its site does that later`() = runBlocking<Unit> {
        has(aniList)
        aniList.logIn(7)
        logins.logOut(2)
        logins.isIn(2) shouldBe false
        logins.lostNow().shouldBeEmpty()
        aniList.logIn(8)
        // Its site did, as the app does on a login that is over
        aniList.logOut()
        logins.lostNow() shouldContainExactly listOf("AniList")
    }

    @Test
    fun `logged out by hand it stays so over a restart, also where the library waits for the login`() =
        runBlocking<Unit> {
            has(aniList)
            val preferences = FakeSharedPreferences(tellsAtOnce = true)
            aniList.logIn(7)
            val before = opened(preferences)
            before.turnedDown(2, login = 7)
            before.waitFor(listOf(2))
            before.logOut(2)
            val after = opened(preferences)
            after.lostNow().shouldBeEmpty()
            after.awaitedNow() shouldBe setOf(2L)
        }

    @Test
    fun `put off it is told less until it is lost anew`() = runBlocking<Unit> {
        has(aniList)
        logins.putOff(listOf(2))
        logins.lost.first() shouldContainExactly listOf(Logins.Lost(2, "AniList", isPutOff = true))
        aniList.logIn(7)
        aniList.logOut()
        logins.lost.first() shouldContainExactly listOf(Logins.Lost(2, "AniList", isPutOff = false))
    }

    @Test
    fun `what 0 21 3 50 and Next 24 waited for is still waited for`() {
        stored[Preference.appStateKey("neiro_tracking_logins_lost")] = """{"2":7,"3":0}"""
        aniList.logIn(7)
        logins.awaitedNow() shouldBe setOf(2L, 3L)
        logins.lostNow() shouldContainExactly listOf("AniList", "Kitsu")
        kitsu.logIn(9)
        runBlocking { logins.renewed.first() } shouldBe setOf(3L)
    }
}
