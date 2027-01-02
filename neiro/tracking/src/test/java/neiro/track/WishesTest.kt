package neiro.track

import io.kotest.assertions.withClue
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import neiro.db.TestDatabase
import neiro.library.SeriesKey
import neiro.series.FakeSeriesSettings
import neiro.series.FakeSharedPreferences
import neiro.track.Wishes.Companion.TRACKERS_UNLINKED
import neiro.track.Wishes.Companion.TRACKING_ASKED
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.domain.manga.model.Manga

/** What the user kept a series off stays so, however it is stored, joined or broken: lists are often public. */
class WishesTest {

    private val base = TestDatabase(Dispatchers.Unconfined)
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val settings = FakeSeriesSettings()
    private val logins = Logins(
        listOf(FakeTracker(PUBLIC, login = 1), FakeTracker(PRIVATE, login = 1)),
        base.db,
        AndroidPreferenceStore(FakeSharedPreferences()),
        scope,
    )
    private val wishes = Wishes(settings, logins)
    private val series = Manga.create().copy(id = 1, source = 7, url = "/1")
    private val other = Manga.create().copy(id = 2, source = 8, url = "/2")

    @AfterEach
    fun tearDown() {
        scope.cancel()
        base.close()
    }

    private fun stored(value: String?, of: Manga = series) = settings.set(SeriesKey.of(of), TRACKERS_UNLINKED, value)

    /** Where [of] may still go, and whether only privately. */
    private fun open(of: Manga = series): Pair<List<Long>, Boolean> = wishes.leftOut(of).let { leftOut ->
        listOf(PUBLIC, PRIVATE, LATER).filterNot { leftOut.has(it, canBePrivate = it != PUBLIC) } to leftOut.isPrivate
    }

    @Test
    fun `each word a version of the app stored still says the same`() {
        mapOf(
            null to (listOf(PUBLIC, PRIVATE, LATER) to false),
            """["1"]""" to (listOf(PRIVATE, LATER) to false),
            """["1","2","all"]""" to (emptyList<Long>() to false),
            """["public"]""" to (listOf(PRIVATE, LATER) to true),
            """["2","public"]""" to (listOf(LATER) to true),
        ).forEach { (value, where) ->
            stored(value)
            withClue(value) { open() shouldBe where }
        }
    }

    @Test
    fun `what can't be read counts as left out, and what he says after that stays private`() {
        for (broken in listOf("", "[", """{"1":2}""")) {
            stored(broken)
            withClue(broken) { open() shouldBe (emptyList<Long>() to true) }
        }
        wishes.letIn(series, setOf(PRIVATE))
        open() shouldBe (listOf(PRIVATE, LATER) to true)
        // In a backup too, where a value nobody can read would be dropped
        Wishes.readLeftOut("[") shouldBe """["all","public"]"""
        Wishes.readLeftOut("[]") shouldBe null

        stored(null)
        settings.isBroken = true
        open() shouldBe (emptyList<Long>() to true)
    }

    @Test
    fun `taken along, kept off or private on either side stays so`() = runBlocking<Unit> {
        for ((own, its) in listOf("""["1"]""" to """["public"]""", """["public"]""" to """["1"]""")) {
            stored(own, other)
            stored(its, series)
            val taken = wishes.takeAlong(series, other, keepsOwn = true, hasPrivateEntry = false)
            open(other) shouldBe (listOf(PRIVATE, LATER) to true)
            taken.now.isPrivate.shouldBeTrue()
            taken.own.isPrivate shouldBe ("public" in own)
        }
        stored("[", series)
        stored(null, other)
        val _ = wishes.takeAlong(series, other, keepsOwn = false, hasPrivateEntry = false)
        open(other) shouldBe (emptyList<Long>() to true)
    }

    @Test
    fun `what he was asked is added to, as earlier versions kept it`() {
        settings.set(SeriesKey.of(series), TRACKING_ASKED, """["2","shown"]""")
        wishes.setAsked(series, listOf(PUBLIC))
        wishes.asked(series).let { asked ->
            listOf(PUBLIC, PRIVATE, LATER).filter { it in asked } shouldBe listOf(PUBLIC, PRIVATE)
            asked.wasShown.shouldBeTrue()
            asked.isGivenUp.shouldBeFalse()
        }
        wishes.giveUp(series)
        settings.get(SeriesKey.of(series), TRACKING_ASKED) shouldBe """["1","2","none","shown"]"""
    }

    private companion object {
        const val PUBLIC = 1L
        const val PRIVATE = 2L

        /** One he logs in to later. */
        const val LATER = 3L
    }
}
