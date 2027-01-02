package neiro.track

import android.content.Context
import android.webkit.CookieManager
import eu.kanade.domain.track.interactor.TrackChapter
import eu.kanade.domain.track.model.toDomainTrack
import eu.kanade.domain.track.service.DelayedTrackingUpdateWorker
import eu.kanade.domain.track.service.TrackPreferences
import eu.kanade.domain.track.store.DelayedTrackingStore
import eu.kanade.tachiyomi.data.track.TrackerDependencies
import eu.kanade.tachiyomi.data.track.model.TrackSearch
import eu.kanade.tachiyomi.data.track.timeZoneContext
import eu.kanade.tachiyomi.network.interceptor.CloudflareChallengeQueue
import eu.kanade.tachiyomi.network.interceptor.CloudflareInterceptor
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import neiro.network.AsksUser
import neiro.network.CheckNeeded
import neiro.network.askingUser
import neiro.network.followAsker
import neiro.series.FakeSharedPreferences
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.track.model.Track
import tachiyomi.i18n.MR
import java.io.IOException
import java.util.concurrent.CountDownLatch
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TestTimeSource

/** Anime-Planet behind a check of Cloudflare's: the login stays, and what is read meanwhile comes there after it. */
class AnimePlanetCheckTest {

    /** The site with the user's one entry. */
    private var isChecked = false
    private var isPageChecked = false
    private var isWriteChecked = false
    private var token = "abc1"
    private var progress = 3
    private var page: () -> String = { signedIn() }
    private val asked = ArrayList<String>()

    /** The app's own tries at a check, each in a WebView. */
    private var webViews = 0

    /** What was shown to him, and whether he passes it. */
    private var dialogs = 0
    private var passes = false
    private val checks = CloudflareChallengeQueue(mockk { every { showCloudflareChallenges.get() } returns true })

    private val context = mockk<Context>(relaxed = true)
    private val cookies = mockk<CookieManager>(relaxed = true)

    private val cloudflare = mockk<CloudflareInterceptor> {
        every { intercept(any()) } answers {
            val chain = firstArg<Interceptor.Chain>()
            val response = chain.proceed(chain.request())
            if (response.header("cf-mitigated") == null) return@answers response
            if (AsksUser.of(chain.call())?.isTurnedDown == false) {
                dialogs++
                if (passes) {
                    isChecked = false
                    return@answers chain.proceed(chain.request())
                }
                AsksUser.of(chain.call())?.turnDown()
            }
            webViews++
            throw IOException(context.stringResource(MR.strings.information_cloudflare_bypass_failure))
        }
    }
    private val client = OkHttpClient.Builder().followAsker().addInterceptor(cloudflare).addInterceptor { chain ->
        val path = chain.request().url.encodedPath
        synchronized(asked) { asked += path }
        val answer = Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).message("")
        val isWrite = path.startsWith("/api/") && "/get/" !in path
        if (isChecked || (isPageChecked && path == "/") || (isWriteChecked && isWrite)) {
            answer.code(403).header("cf-mitigated", "challenge").body("Just a moment...".toResponseBody()).build()
        } else {
            answer.code(200).body(answerTo(path).toResponseBody()).build()
        }
    }.build()

    private val dependencies = TrackerDependencies(
        context = context,
        trackPreferences = TrackPreferences(AndroidPreferenceStore(FakeSharedPreferences())),
        networkHelper = lazy { mockk { every { client } returns this@AnimePlanetCheckTest.client } },
        addTracks = lazy { mockk() },
        upsertTrack = lazy { mockk() },
        timeZoneContext = timeZoneContext("Asia/Tokyo"),
    )
    private val tracker = AnimePlanet(dependencies, Json, checks).apply { saveCredentials("me", "abc1") }

    private var link: Track = entry().apply { id = 5 }.toDomainTrack(idRequired = true)!!
    private val queue = DelayedTrackingStore(
        mockk { every { getSharedPreferences(any(), any()) } returns FakeSharedPreferences() },
    )
    private val trackChapter = TrackChapter(
        mockk { coEvery { await(1) } answers { listOf(link) } },
        mockk { every { get(AnimePlanet.ID) } returns tracker },
        mockk { coEvery { await(any()) } answers { link = firstArg() } },
        queue,
    )

    private fun signedIn() = """window.AP_VARS = { IS_USER_LOGGED_IN: true, USER_ID: 7, USER_NAME: "me", };
        var TOKEN = '$token';"""

    private fun signedOut() = "window.AP_VARS = { }; var TOKEN = '';"

    private fun answerTo(path: String): String {
        if (path == "/") return page()
        if (!path.endsWith("/$token")) return "Forbidden"
        val (op, _, _, value) = path.removePrefix("/api/list/").split("/")
        if (op == "update") {
            progress = value.toInt()
            return """{"success":true,"amountRead":$progress}"""
        }
        return """<form class="myListBar" data-id="7"><select class="changeStatus">
            <option value="2" selected></option></select><select class="chapters" data-eps="90">
            <option value="$progress" selected></option></select></form>"""
    }

    private fun entry() = TrackSearch.create(AnimePlanet.ID).apply {
        manga_id = 1
        remote_id = 7
        title = "Harbour"
        tracking_url = "https://www.anime-planet.com/manga/harbour"
        status = AnimePlanet.READING
        last_chapter_read = 3.0
    }

    private suspend fun read(chapter: Int) = trackChapter.await(context, 1, chapter.toDouble())

    /** What waited was started [once], and the queue also for each chapter that failed: [chapters] times in all. */
    private fun wentOn(once: Int, chapters: Int) {
        verify(exactly = chapters) { DelayedTrackingUpdateWorker.setupTask(context) }
        verify(exactly = once) { AutoTrackingWorker.start(context) }
        verify(exactly = once) { ScanWorker.start(context) }
    }

    private suspend fun tries(block: suspend () -> Any) {
        val _ = runCatching { block() }
    }

    /** What the worker for the queue does. */
    private suspend fun sendQueue() = queue.getItems().forEach {
        trackChapter.await(context, 1, it.lastChapterRead.toDouble(), setupJobOnFailure = false)
    }

    @BeforeEach
    fun setUp() {
        mockkStatic(CookieManager::class)
        every { CookieManager.getInstance() } returns cookies
        mockkObject(DelayedTrackingUpdateWorker.Companion, AutoTrackingWorker.Companion, ScanWorker.Companion)
        every { DelayedTrackingUpdateWorker.setupTask(any()) } returns Unit
        every { AutoTrackingWorker.start(any()) } returns Unit
        every { ScanWorker.start(any()) } returns Unit
    }

    @AfterEach
    fun tearDown() {
        unmockkStatic(CookieManager::class)
        unmockkObject(DelayedTrackingUpdateWorker.Companion, AutoTrackingWorker.Companion, ScanWorker.Companion)
    }

    @Test
    fun `chapters read while there is a check are sent once it is passed`() = runBlocking<Unit> {
        isChecked = true
        read(4)
        tracker.isLoggedIn shouldBe true
        read(5)
        queue.getItems().single().lastChapterRead shouldBe 5f

        isChecked = false
        tracker.signIn() shouldBe "me"
        // For each chapter that failed
        wentOn(once = 1, chapters = 3)
        sendQueue()
        progress shouldBe 5
        queue.getItems().shouldBeEmpty()
    }

    @Test
    fun `it couldn't be reached, he isn't logged out`() = runBlocking<Unit> {
        isChecked = true
        val e = shouldThrow<Exception> { ListEntry.readList(tracker, entry()) }
        Refusal.of(tracker, e) shouldBe null
        tracker.isLoggedIn shouldBe true
    }

    @Test
    fun `a check while the session is read keeps the login`() = runBlocking<Unit> {
        // The token went stale, and the page with the new one has the check
        token = "abc2"
        isPageChecked = true
        shouldThrow<IOException> { tracker.refresh(entry()) }
        asked.last() shouldBe "/"
        tracker.isLoggedIn shouldBe true
        tracker.refreshUser()
        tracker.isLoggedIn shouldBe true

        isPageChecked = false
        val _ = tracker.signIn()
        tracker.refresh(entry()).last_chapter_read shouldBe 3.0
    }

    @Test
    fun `a page that isn't the site's own keeps the login`() = runBlocking<Unit> {
        token = "abc2"
        listOf("<html>Down for maintenance</html>", "", "Checking your browser").forEach { html ->
            page = { html }
            Refusal.of(tracker, shouldThrow<Exception> { tracker.refresh(entry()) }) shouldBe null
        }
        tracker.isLoggedIn shouldBe true
    }

    @Test
    fun `the site itself signs him out`() = runBlocking<Unit> {
        token = "abc2"
        page = { signedOut() }
        val e = shouldThrow<AnimePlanetApi.SignedOut> { tracker.refresh(entry()) }
        tracker.isLoggedIn shouldBe false
        Refusal.of(tracker, e) shouldBe Refusal.LoggedOut
    }

    @Test
    fun `no more than one WebView for a check`() = runBlocking<Unit> {
        isChecked = true
        // Together, then one after the other
        List(5) { async(Dispatchers.IO) { tries { tracker.refresh(entry()) } } }.awaitAll()
        repeat(5) { tries { tracker.refresh(entry()) } }
        webViews shouldBe 1
        asked.size shouldBe 1

        // On the site's page the check is his
        repeat(3) { tries { tracker.signIn() } }
        webViews shouldBe 1
        tracker.isLoggedIn shouldBe true
    }

    @Test
    fun `after a while it is tried again`() = runBlocking<Unit> {
        val time = TestTimeSource()
        val api = AnimePlanetApi(tracker, client, Json, context, time)
        isChecked = true
        repeat(2) { tries { api.getEntry(7) } }
        time += 14.minutes
        tries { api.getEntry(7) }
        webViews shouldBe 1
        time += 2.minutes
        tries { api.getEntry(7) }
        webViews shouldBe 2
        tracker.needsCheck shouldBe true

        // The check is gone by itself
        isChecked = false
        time += 16.minutes
        api.getEntry(7).chapters shouldBe 3
        tracker.needsCheck shouldBe false
    }

    @Test
    fun `chapters that wait are sent when the check went away by itself`() = runBlocking<Unit> {
        isChecked = true
        read(4)
        // The queue's worker has given up by now, and Cloudflare stopped asking
        isChecked = false
        val api = AnimePlanetApi(tracker, client, Json, context, TestTimeSource())
        repeat(2) { api.getEntry(7).chapters shouldBe 3 }
        tracker.needsCheck shouldBe false
        wentOn(once = 1, chapters = 2)
    }

    @Test
    fun `he is told when the site lets him in and not the app, and not before`() = runBlocking<Unit> {
        val told = ArrayList<Exception>()
        val signIn = SignInCheck { val _ = tracker.signIn() }
        isChecked = true
        signIn.onPage { told += it } shouldBe false
        signIn.onPage("<html>Just a moment...</html>") { told += it } shouldBe false
        told.shouldBeEmpty()
        // As a WebView hands it out
        val html = Json.encodeToString("<html><script>${signedIn()}</script></html>")
        signIn.onPage(html) { told += it } shouldBe false
        told.single().shouldBeInstanceOf<CheckNeeded>()

        isChecked = false
        signIn.onPage(html) { told += it } shouldBe true
        told.size shouldBe 1
    }

    @Test
    fun `a page that opens while it is asked has it asked again, and only that counts`() = runBlocking<Unit> {
        val told = ArrayList<Exception>()
        val html = signedIn()
        var asks = 0
        var passes: suspend () -> Unit = {}
        val signIn = SignInCheck {
            // He passes the check while the first is out
            if (++asks == 1) {
                passes()
                throw CheckNeeded("Check")
            }
        }
        passes = { signIn.onPage(html) { told += it } shouldBe false }
        signIn.onPage { told += it } shouldBe true
        asks shouldBe 2
        told.shouldBeEmpty()
    }

    @Test
    fun `he passes a check where he is, and what waited goes at once`() = runBlocking<Unit> {
        isChecked = true
        read(4)
        dialogs shouldBe 0
        // The app is in front
        val screen = launch(Dispatchers.Unconfined) { checks.challenges.collect {} }
        // Though it was tried just now. He cancels, then thinks better of it
        tries { askingUser { tracker.update(entry()) } }
        dialogs shouldBe 1
        // In the background nothing more is tried
        read(4)
        webViews shouldBe 2
        passes = true
        askingUser { tracker.refresh(entry()) }.last_chapter_read shouldBe 3.0
        dialogs shouldBe 2
        tracker.needsCheck shouldBe false
        wentOn(once = 1, chapters = 3)
        askingUser { tracker.refresh(entry()) }.last_chapter_read shouldBe 3.0
        wentOn(once = 1, chapters = 3)
        sendQueue()
        progress shouldBe 4
        screen.cancel()
    }

    @Test
    fun `gone on the site's page, what waited goes even if that doesn't say who he is`() = runBlocking<Unit> {
        isChecked = true
        read(4)
        shouldThrow<CheckNeeded> { tracker.signIn() }
        wentOn(once = 0, chapters = 1)
        isChecked = false
        page = { "Down for maintenance" }
        shouldThrow<IOException> { tracker.signIn() }
        wentOn(once = 1, chapters = 2)
    }

    @Test
    fun `after Cancel only he is asked again, the background keeps its quiet time`() = runBlocking<Unit> {
        val time = TestTimeSource()
        val api = AnimePlanetApi(tracker, client, Json, context, time) { checks.canAsk(AsksUser.here()) }
        val screen = launch(Dispatchers.Unconfined) { checks.challenges.collect {} }
        isChecked = true
        tries { api.getEntry(7) }
        time += 10.minutes
        askingUser {
            tries { api.getEntry(7) }
            // The rest of what he tapped
            tries { api.getEntry(7) }
        }
        dialogs shouldBe 1
        asked.size shouldBe 2
        // From his Cancel on
        time += 14.minutes
        tries { api.getEntry(7) }
        asked.size shouldBe 2
        askingUser { tries { api.getEntry(7) } }
        dialogs shouldBe 2
        time += 16.minutes
        tries { api.getEntry(7) }
        asked.size shouldBe 4
        dialogs shouldBe 2
        screen.cancel()
    }

    @Test
    fun `a check that comes between reading and changing his list is told once`() = runBlocking<Unit> {
        val link = link
        val changes = ListChanges(
            mockk {
                coEvery { links(any()) } returns listOf(link)
                every { loggedIn(any()) } returns tracker
            },
            mockk { coEvery { await(any(), any()) } returns emptyList() },
        )
        var told = 0
        val listening = launch(Dispatchers.Unconfined) { tracker.tellsOfCheck.collect { told++ } }
        isWriteChecked = true
        changes.setStatus(Manga.create(), ListStatus.DROPPED) shouldBe emptyMap()
        asked.last() shouldBe "/api/list/status/manga/7/${AnimePlanet.DROPPED}/$token"
        told shouldBe 1
        // Changed for this tracker alone. A toast too would need Android here
        tracker.setRemoteStatus(entry(), AnimePlanet.DROPPED)
        told shouldBe 2
        listening.cancel()
    }

    @Test
    fun `he is told of the check for what he changed himself, once`() = runBlocking<Unit> {
        var told = 0
        val listening = launch(Dispatchers.Unconfined) { tracker.tellsOfCheck.collect { told++ } }
        isChecked = true
        read(4)
        told shouldBe 0
        tracker.setRemoteScore(entry(), "-")
        told shouldBe 1
        listening.cancel()

        // Nobody listens: he is told by the next page, and not by the one after it
        tracker.setRemoteScore(entry(), "-")
        repeat(2) { launch(Dispatchers.Unconfined) { tracker.tellsOfCheck.collect { told++ } }.cancel() }
        told shouldBe 2
    }

    @Test
    fun `an answer from before a logout doesn't undo the next login`() = runBlocking<Unit> {
        val isAsked = CountDownLatch(1)
        val isLoggedOut = CountDownLatch(1)
        page = {
            isAsked.countDown()
            isLoggedOut.await()
            signedOut()
        }
        val old = async(Dispatchers.IO) { tracker.refreshUser() }
        isAsked.await()
        tracker.logout()
        // The site's page has signed him in meanwhile
        tracker.saveCredentials("me", "abc1")
        isLoggedOut.countDown()
        old.await()
        tracker.isLoggedIn shouldBe true
        // By the logout, and not again
        verify(exactly = 1) { cookies.setCookie(any(), match<String> { it.startsWith("REMEMBERME=") }) }
    }
}
