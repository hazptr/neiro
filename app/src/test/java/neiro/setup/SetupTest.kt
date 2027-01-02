package neiro.setup

import eu.kanade.tachiyomi.extension.model.Extension
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import mihon.domain.extension.model.ContentWarning
import neiro.downloads.MoveState
import neiro.home.HomeLayout
import neiro.home.HomePreferences
import neiro.look.Look
import neiro.look.LookPreferences
import neiro.series.FakeSharedPreferences
import neiro.track.Logins
import neiro.track.ScanNews
import neiro.track.ScanState
import neiro.updates.RunningUpdate
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.AndroidPreferenceStore

class SetupTest {

    @Test
    fun `every stage`() {
        listOf(true, false).map { setupStage(done = false, inside = false, isEmpty = it) } shouldBe
            List(2) { SetupStage.FIRST }
        setupStage(done = false, inside = true, isEmpty = true) shouldBe SetupStage.DONE
        setupStage(done = false, inside = true, isEmpty = false) shouldBe SetupStage.UPDATED
        listOf(true, false).forEach { inside ->
            listOf(true, false).map { setupStage(done = true, inside, it) } shouldBe List(2) { SetupStage.DONE }
        }
    }

    /** An app's preferences and its next start, which reads the flags as [Setup] does. */
    private class Phone(vararg left: Pair<String, Any>) {
        val store = AndroidPreferenceStore(FakeSharedPreferences(mapOf(*left)))
        val looks = LookPreferences(store)
        val home = HomePreferences(store)
        private val inside = store.getBoolean(INSIDE, false)
        private val done = store.getBoolean(DONE, false)

        fun start(isEmpty: Boolean = false): SetupStage {
            home.carryOldTabs()
            Setup.onAppStart(store, mockk(relaxed = true) { every { shownOnboardingFlow } returns inside })
            return setupStage(done.get(), inside.get(), isEmpty)
        }

        fun finish() {
            inside.set(true)
            done.set(true)
        }

        fun restore(vararg backup: Pair<String, String>) =
            backup.forEach { (key, value) -> store.getString(key).set(value) }

        val all get() = store.getAll().toMap()
        val way get() = Way.of(looks.look.get(), home.layout)
    }

    /** What 0.21.3.45 leaves: its onboarding done and none of the later flags. */
    private fun released(vararg more: Pair<String, Any>) =
        Phone(INSIDE to true, "__APP_STATE_last_version_code" to 3945, *more)

    @Test
    fun `an update asks until Start, once`() {
        val phone = released()
        phone.start() shouldBe SetupStage.UPDATED
        phone.way shouldBe Way.BEFORE
        // Killed
        val before = phone.all
        phone.start() shouldBe SetupStage.UPDATED
        phone.all shouldBe before
        phone.finish()
        phone.start() shouldBe SetupStage.DONE
        phone.way shouldBe Way.BEFORE
    }

    @Test
    fun `what was picked before the app was killed stays picked`() {
        val phone = released(ORDER to "browse,library,updates,history,more")
        val _ = phone.start()
        Way.pick(Way.CUT, phone.looks, phone.home)
        phone.start() shouldBe SetupStage.UPDATED
        phone.way shouldBe Way.CUT
        phone.home.tabs.get() shouldBe ""
        // A look's layout may be the other one, and a tap on it leaves that
        phone.home.layout = HomeLayout.LIBRARY_FIRST
        phone.way shouldBe Way.CUT
        Way.pick(Way.CUT, phone.looks, phone.home)
        phone.home.tabs.get() shouldBe "browse,library,updates,history,more"
    }

    @Test
    fun `an update without a library has nothing to choose about`() {
        released().start(isEmpty = true) shouldBe SetupStage.DONE
    }

    @Test
    fun `a new install has the first screen, also with a backup of the released app`() {
        val phone = Phone()
        phone.start(isEmpty = true) shouldBe SetupStage.FIRST
        phone.looks.look.get() shouldBe Look.LINE
        phone.restore(ORDER to "history,library,updates,browse,more")
        phone.start() shouldBe SetupStage.FIRST
        phone.looks.look.get() shouldBe Look.LINE
        phone.home.layout shouldBe HomeLayout.HOME_FIRST
        phone.finish()
        phone.start() shouldBe SetupStage.DONE
    }

    @Test
    fun `an app that has been through setup isn't asked, whatever its look`() {
        val left = arrayOf<Pair<String, Any>>(INSIDE to true, DONE to true, "__APP_STATE_neiro_look" to "CUT")
        val phone = Phone(*left)
        phone.start() shouldBe SetupStage.DONE
        phone.all shouldBe mapOf(*left)
    }

    @Test
    fun `As before changes nothing, and brings all of it back`() {
        val phone = released(
            ORDER to "updates,library,history,browse,more",
            HIDDEN to setOf("history"),
            "pref_display_mode_library" to "LIST",
            "pref_neiro_library_all_tile" to false,
        )
        val _ = phone.start()
        val before = phone.all
        before["pref_neiro_tabs"] shouldBe "updates,library,browse,more"
        before["pref_neiro_opens_on"] shouldBe "NEW"
        before["pref_display_mode_library"] shouldBe "LIST"
        before["pref_neiro_library_all_tile"] shouldBe false
        Way.pick(Way.BEFORE, phone.looks, phone.home)
        phone.all shouldBe before
        Way.pick(Way.LINE, phone.looks, phone.home)
        phone.way shouldBe Way.LINE
        Way.pick(Way.BEFORE, phone.looks, phone.home)
        phone.all shouldBe before
    }

    @Test
    fun `nothing to do`() {
        needs(NeedFacts()) shouldBe emptyList()
    }

    @Test
    fun `sources without a store, before and after the stores were asked`() {
        val facts = NeedFacts(missing = listOf(1, 2, 3))
        needs(facts.copy(hasStores = false)) shouldBe listOf(Need.NoStore(listOf(1, 2, 3)))
        needs(facts) shouldBe listOf(Need.Missing(listOf(1, 2, 3)))
        needs(facts.copy(getting = Getting(unreachable = true))) shouldBe listOf(Need.Unreachable)
        needs(facts.copy(listed = Listed(setOf(1, 2, 9), isAll = true), getting = Getting(failed = setOf(2)))) shouldBe
            listOf(Need.Missing(listOf(1)), Need.NotDownloaded(listOf(2)), Need.Elsewhere(listOf(3)))
        needs(facts.copy(getting = Getting(running = true, wanted = setOf(1, 2), arrived = setOf(1)))) shouldBe
            listOf(Need.Getting(1, 2))
    }

    @Test
    fun `a no to one keeps it missing, a no to installing says so`() {
        val facts = NeedFacts(missing = listOf(1, 2), listed = Listed(setOf(1, 2), isAll = true))
        needs(facts.copy(getting = Getting(running = true, wanted = setOf(1, 2, 3), declined = setOf(1)))) shouldBe
            listOf(Need.Getting(1, 3))
        needs(facts.copy(getting = Getting(declined = setOf(1)))) shouldBe listOf(Need.Missing(listOf(1, 2)))
        needs(facts.copy(getting = Getting(refused = true))) shouldBe listOf(Need.NotAllowed(listOf(1, 2)))
    }

    @Test
    fun `sources the user saw no store has come back only with a store that has them`() {
        val facts = NeedFacts(missing = listOf(1, 2), seen = setOf(1, 2))
        needs(facts) shouldBe emptyList()
        needs(facts.copy(listed = Listed(setOf(2), isAll = true))) shouldBe listOf(Need.Missing(listOf(2)))
    }

    @Test
    fun `sources he said not now to wait until another is missing`() {
        val facts = NeedFacts(missing = listOf(1, 2), putOff = setOf(1, 2))
        needs(facts).single().isPutOff shouldBe true
        needs(facts.copy(missing = listOf(1, 2, 3))).single().isPutOff shouldBe false
        // What he does on a series himself is answered
        needs(facts.copy(getting = Getting(unreachable = true))).single().isPutOff shouldBe false
    }

    @Test
    fun `a source that isn't here comes from a store, a new store or not at all`() {
        sourceWay(1, hasStores = false, Listed()) shouldBe SourceWay.STORE
        sourceWay(1, hasStores = true, Listed()) shouldBe SourceWay.GET
        sourceWay(1, hasStores = true, Listed(setOf(1), isAll = true)) shouldBe SourceWay.GET
        sourceWay(1, hasStores = true, Listed(setOf(2), isAll = true)) shouldBe SourceWay.MIGRATE
    }

    @Test
    fun `a source isn't given up while a store that may have it didn't answer`() {
        val listed = Listed(setOf(2), isAll = false)
        sourceWay(1, hasStores = true, listed) shouldBe SourceWay.GET
        val facts = NeedFacts(missing = listOf(1, 2), listed = listed)
        needs(facts) shouldBe listOf(Need.Missing(listOf(1, 2)))
        needs(facts.copy(getting = Getting(unreachable = true))) shouldBe
            listOf(Need.Unreachable, Need.Missing(listOf(2)))
    }

    @Test
    fun `a library update is said after what else runs, and waits for nothing`() {
        val updating = NeedFacts(updating = RunningUpdate(run = 1, total = 40, done = 12), folderGone = true)
        needs(updating) shouldBe listOf(Need.Updating(12, 40), Need.FolderGone)
        needs(updating).filter { it.isNow } shouldBe listOf(Need.Updating(12, 40))
        needs(updating.copy(missing = listOf(1))).first() shouldBe Need.Updating(12, 40)
    }

    @Test
    fun `downloads on their way are said over the tabs, stuck ones in More`() {
        val moving = needs(NeedFacts(move = MoveState.Running(0.5f)))
        moving shouldBe listOf(Need.Moving(0.5f))
        moving.single().isNow shouldBe true
        val stuck = needs(NeedFacts(move = MoveState.Stuck(space = 7)))
        stuck shouldBe listOf(Need.NotMoved(7))
        (stuck.single().isAboutStorage && !stuck.single().isNow) shouldBe true
    }

    @Test
    fun `a queue without space is said until the folder itself is gone`() {
        val need = needs(NeedFacts(noSpace = true)).single()
        need shouldBe Need.NoSpace
        (need.isAboutStorage && need.stopsDownloads && !need.isNow) shouldBe true
        needs(NeedFacts(noSpace = true, folderGone = true)) shouldBe listOf(Need.FolderGone)
    }

    @Test
    fun `the rest in order`() {
        val lost = listOf(Logins.Lost(2, "AniList", isPutOff = true), Logins.Lost(3, "Kitsu", isPutOff = false))
        needs(NeedFacts(notRestored = 3, folderGone = true, loggedOut = lost, unlinked = 5)) shouldBe
            listOf(Need.NotRestored(3), Need.FolderGone, Need.LoggedOut(lost), Need.Unlinked(5))
        // A series that won't open comes before one that isn't tracked
        needs(NeedFacts(missing = listOf(1), loggedOut = lost)).first() shouldBe Need.Missing(listOf(1))
        // A new one is said over the tabs again, with the one he put off
        Need.LoggedOut(lost).isPutOff shouldBe false
        Need.LoggedOut(lost.take(1)).isPutOff shouldBe true
    }

    @Test
    fun `a scan is said over the tabs until its end was seen, what is to be asked only on Home`() {
        val runs = ScanNews(ScanState.Running(31, 89), cover = null)
        needs(NeedFacts(scan = runs, asksTracking = true)) shouldBe listOf(Need.Scan(runs), Need.Tracking)
        val over = ScanNews(ScanState.Over(tracked = 24, ready = 0, toCheck = 12), cover = null)
        val facts = NeedFacts(scan = over, unlinked = 87)
        needs(facts) shouldBe listOf(Need.Scan(over), Need.Unlinked(87))
        needs(facts).map { it.isNow } shouldBe listOf(true, false)
        // One question at a time
        needs(NeedFacts(unlinked = 87, asksTracking = true)) shouldBe listOf(Need.Tracking)
    }

    @Test
    fun `the newest listing of each missing source, the one read last first`() {
        val old = extension("a", version = 1, 1, 2)
        val new = extension("a", version = 2, 1, 2)
        val other = extension("b", version = 1, 3)
        listingsFor(listOf(3, 2, 7, 1), listOf(old, new, other)) shouldBe
            mapOf(other to listOf(3L), new to listOf(2L, 1L))
        listingsFor(listOf(3, 2, 7, 1), listOf(old, new, other)).keys.toList() shouldBe listOf(other, new)
    }

    @Test
    fun `what an unreadable file is`() {
        FileProblem.of(byteArrayOf(0x1f, 0x8b.toByte())) shouldBe FileProblem.DAMAGED
        FileProblem.of("{\"".toByteArray()) shouldBe FileProblem.JSON
        FileProblem.of("PK".toByteArray()) shouldBe FileProblem.NOT_A_BACKUP
        FileProblem.of(byteArrayOf()) shouldBe FileProblem.NOT_A_BACKUP
    }

    private fun extension(name: String, version: Long, vararg sources: Long) = Extension.Available(
        name = name,
        pkgName = name,
        versionName = "$version",
        versionCode = version,
        libVersion = 1.6,
        lang = "en",
        contentWarning = ContentWarning.SAFE,
        sources = sources.map { Extension.Available.Source(it, "en", name, "") },
        apkUrl = "",
        iconUrl = "",
        store = mockk(),
    )

    private companion object {
        const val INSIDE = "__APP_STATE_onboarding_complete"
        const val DONE = "__APP_STATE_neiro_setup_done"
        const val ORDER = "pref_neiro_tab_order"
        const val HIDDEN = "pref_neiro_hidden_tabs"
    }
}
