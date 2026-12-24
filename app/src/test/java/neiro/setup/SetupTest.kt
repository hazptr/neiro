package neiro.setup

import eu.kanade.domain.base.BasePreferences
import eu.kanade.tachiyomi.extension.model.Extension
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import mihon.domain.extension.model.ContentWarning
import neiro.look.Look
import neiro.look.LookPreferences
import neiro.series.FakeSharedPreferences
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.AndroidPreferenceStore

class SetupTest {

    @Test
    fun `every stage`() {
        fun stages(done: Boolean, inside: Boolean) = listOf(true, false).flatMap { empty ->
            listOf(false, true).map { restoring -> setupStage(done, inside, empty, restoring) }
        }
        // Empty, empty and restoring, a library, a library and restoring
        stages(done = false, inside = false) shouldBe
            listOf(SetupStage.FIRST, SetupStage.FIRST, SetupStage.PANEL, SetupStage.FIRST)
        stages(done = false, inside = true) shouldBe
            listOf(SetupStage.DONE, SetupStage.PANEL, SetupStage.PANEL, SetupStage.PANEL)
        stages(done = true, inside = false) shouldBe List(4) { SetupStage.DONE }
        stages(done = true, inside = true) shouldBe List(4) { SetupStage.DONE }
    }

    @Test
    fun `an update stays with Material and a new install starts on Line, once`() {
        fun start(updated: Boolean): AndroidPreferenceStore {
            val store = AndroidPreferenceStore(FakeSharedPreferences())
            val inside = store.getBoolean("inside", updated)
            val base = mockk<BasePreferences>(relaxed = true) { every { shownOnboardingFlow } returns inside }
            Setup.onAppStart(store, base)
            // Killed before setup was done
            inside.set(true)
            Setup.onAppStart(store, base)
            return store
        }
        LookPreferences(start(updated = true)).look.get() shouldBe Look.MATERIAL
        LookPreferences(start(updated = false)).look.get() shouldBe Look.LINE
    }

    @Test
    fun `nothing to do`() {
        needs(NeedFacts()) shouldBe emptyList()
    }

    @Test
    fun `a restore comes first and sources wait for it`() {
        needs(NeedFacts(restoring = 0.4f, stopped = true, missing = listOf(1), noFolder = true)) shouldBe
            listOf(Need.Restoring(0.4f), Need.NoFolder)
        needs(NeedFacts(stopped = true, missing = listOf(1))) shouldBe
            listOf(Need.Stopped, Need.Missing(listOf(1)))
    }

    @Test
    fun `sources without a store, before and after the stores were asked`() {
        val facts = NeedFacts(missing = listOf(1, 2, 3))
        needs(facts.copy(hasStores = false)) shouldBe listOf(Need.NoStore(listOf(1, 2, 3)))
        needs(facts) shouldBe listOf(Need.Missing(listOf(1, 2, 3)))
        needs(facts.copy(getting = Getting(unreachable = true))) shouldBe listOf(Need.Unreachable)
        needs(facts.copy(listed = setOf(1, 2, 9), getting = Getting(failed = setOf(2)))) shouldBe
            listOf(Need.Missing(listOf(1)), Need.NotDownloaded(listOf(2)), Need.Elsewhere(listOf(3)))
        needs(facts.copy(getting = Getting(running = true, wanted = setOf(1, 2), arrived = setOf(1)))) shouldBe
            listOf(Need.Getting(1, 2))
    }

    @Test
    fun `a no to one keeps it missing, a no to installing says so`() {
        val facts = NeedFacts(missing = listOf(1, 2), listed = setOf(1, 2))
        needs(facts.copy(getting = Getting(running = true, wanted = setOf(1, 2, 3), declined = setOf(1)))) shouldBe
            listOf(Need.Getting(1, 3))
        needs(facts.copy(getting = Getting(declined = setOf(1)))) shouldBe listOf(Need.Missing(listOf(1, 2)))
        needs(facts.copy(getting = Getting(refused = true))) shouldBe listOf(Need.NotAllowed(listOf(1, 2)))
    }

    @Test
    fun `sources the user saw no store has come back only with a store that has them`() {
        val facts = NeedFacts(missing = listOf(1, 2), seen = setOf(1, 2))
        needs(facts) shouldBe emptyList()
        needs(facts.copy(listed = setOf(2))) shouldBe listOf(Need.Missing(listOf(2)))
    }

    @Test
    fun `the rest in order`() {
        needs(NeedFacts(notRestored = 3, noFolder = true, loggedOut = 2)) shouldBe
            listOf(Need.NotRestored(3), Need.NoFolder, Need.LoggedOut(2))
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
        FileProblem.kindOf(byteArrayOf(0x1f, 0x8b.toByte())) shouldBe FileProblem.Kind.DAMAGED
        FileProblem.kindOf("{\"".toByteArray()) shouldBe FileProblem.Kind.JSON
        FileProblem.kindOf("PK".toByteArray()) shouldBe FileProblem.Kind.NOT_A_BACKUP
        FileProblem.kindOf(byteArrayOf()) shouldBe FileProblem.Kind.NOT_A_BACKUP
    }

    @Test
    fun `the folder a backup came from`() {
        Restore.folderOf("primary:Mihon/autobackup/a.tachibk") shouldBe "primary:Mihon"
        Restore.folderOf("primary:Download/a.tachibk") shouldBe "primary:Download"
        Restore.folderOf("primary:a.tachibk") shouldBe null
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
}
