package neiro.extension

import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.extension.model.InstallStep
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import mihon.domain.extension.model.ContentWarning
import neiro.series.FakeSharedPreferences
import neiro.setup.InstallPermission
import neiro.setup.awaitInstall
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.AndroidPreferenceStore

class ExtensionUpdatesTest {

    private val steps = MutableStateFlow<Map<String, InstallStep>>(emptyMap())
    private val refused = MutableStateFlow<Set<String>>(emptySet())
    private var isGiven = true
    private var asked = 0

    /** The installs begun, in order, by package. */
    private val installs = LinkedHashMap<String, MutableStateFlow<InstallStep>>()
    private val loaded = MutableStateFlow(emptyList<Extension.Loaded>())

    private val manager = mockk<ExtensionManager> {
        every { loadedExtensionsFlow } returns loaded
        every { notLoadedExtensionsFlow } returns MutableStateFlow(emptyList())
        every { updateExtension(any()) } answers {
            installs.getOrPut(firstArg<Extension>().pkgName) { MutableStateFlow(InstallStep.Pending) }
        }
        every { cancelInstallUpdateExtension(any()) } returns Unit
    }

    private fun updates(asks: Boolean = true, answer: Boolean = true) = ExtensionUpdates(
        manager,
        InstallPermission(
            AndroidPreferenceStore(FakeSharedPreferences()).getString("wanted", ""),
            asks = { asks },
            isGiven = { isGiven },
            open = {
                asked++
                isGiven = answer
            },
        ),
        steps,
        refused,
        updatingThemselves = MutableStateFlow(emptySet()),
        install = { _, start, _, onStep ->
            start().first {
                onStep(it)
                it.isCompleted()
            }
        },
    )

    private fun extension(name: String, isShared: Boolean = true) = Extension.Loaded(
        name = name,
        pkgName = name,
        versionName = "1.6.1",
        versionCode = 1,
        libVersion = 1.6,
        lang = "en",
        contentWarning = ContentWarning.SAFE,
        isShared = isShared,
        signatures = emptyList(),
        pkgFactory = null,
        sources = emptyList(),
        hasUpdate = true,
    ).also { new -> loaded.update { it + new } }

    private fun TestScope.end(name: String, step: InstallStep) {
        installs.getValue(name).value = step
        runCurrent()
    }

    private fun arrives(name: String) = loaded.update { all ->
        all.map { if (it.name == name) it.copy(hasUpdate = false) else it }
    }

    @Test
    fun `one question after the other, a no and a failure hold up none`() = runTest {
        val all = listOf("a", "b", "c", "d").map { extension(it) }
        val job = launch { updates().run(all) }
        runCurrent()
        installs.keys.toList() shouldBe listOf("a")
        steps.value shouldBe all.associate { it.pkgName to InstallStep.Pending }
        end("a", InstallStep.Idle)
        steps.value.keys shouldBe setOf("b", "c", "d")
        installs.keys.toList() shouldBe listOf("a", "b")
        end("b", InstallStep.Error)
        installs.keys.toList() shouldBe listOf("a", "b", "c")
        end("c", InstallStep.Installing)
        steps.value["c"] shouldBe InstallStep.Installing
        end("c", InstallStep.Installed)
        // The next needn't wait for it to be loaded, its row does
        installs.keys.toList() shouldBe listOf("a", "b", "c", "d")
        steps.value["c"] shouldBe InstallStep.Installing
        arrives("c")
        end("d", InstallStep.Installed)
        arrives("d")
        job.join()
        steps.value shouldBe mapOf("b" to InstallStep.Error)
    }

    @Test
    fun `the permission is asked for once, and only for what needs it`() = runTest {
        isGiven = false
        val all = listOf(extension("a"), extension("b"), extension("own", isShared = false))
        val job = launch { updates().run(all) }
        runCurrent()
        installs.keys.toList() shouldBe listOf("own")
        asked shouldBe 0
        end("own", InstallStep.Installed)
        arrives("own")
        runCurrent()
        end("a", InstallStep.Idle)
        end("b", InstallStep.Idle)
        job.join()
        asked shouldBe 1
        steps.value shouldBe emptyMap()
    }

    @Test
    fun `without the permission none of them is tried`() = runTest {
        isGiven = false
        updates(answer = false).run(listOf(extension("a"), extension("b")))
        asked shouldBe 1
        installs.keys shouldBe emptySet()
        refused.value shouldBe setOf("a", "b")
        steps.value shouldBe mapOf("a" to InstallStep.Error, "b" to InstallStep.Error)
        // Another try
        updates().run(listOf(loaded.value.first()).also { arrives("a") })
        refused.value shouldBe setOf("b")
        steps.value shouldBe mapOf("b" to InstallStep.Error)
    }

    @Test
    fun `an installer that asks nothing takes several at once`() = runTest {
        val job = launch { updates(asks = false).run(listOf("a", "b", "c", "d").map { extension(it) }) }
        runCurrent()
        installs.keys shouldBe setOf("a", "b", "c")
        end("b", InstallStep.Error)
        installs.keys shouldBe setOf("a", "b", "c", "d")
        job.cancel()
    }

    @Test
    fun `one under way isn't started again, one updated meanwhile not at all`() = runTest {
        val all = listOf("a", "b").map { extension(it) }
        val updates = updates()
        val job = launch { updates.run(all) }
        runCurrent()
        updates.run(all)
        arrives("b")
        end("a", InstallStep.Idle)
        job.join()
        installs.keys.toList() shouldBe listOf("a")
        steps.value shouldBe emptyMap()
    }

    @Test
    fun `a listing gone meanwhile ends it`() = runTest {
        every { manager.updateExtension(any()) } returns emptyFlow()
        updates().run(listOf(extension("a")))
        steps.value shouldBe emptyMap()
    }

    @Test
    fun `a question the user left comes up again, a download goes on`() = runTest {
        val leaves = List(4) { CompletableDeferred<Unit>() }
        var left = 0
        val tries = mutableListOf<MutableStateFlow<InstallStep>>()
        var cancelled = 0
        var result: InstallStep? = null
        val job = launch {
            result = awaitInstall(
                asks = true,
                start = { MutableStateFlow<InstallStep>(InstallStep.Downloading).also { tries += it } },
                cancel = { cancelled++ },
                back = {},
                gone = { leaves[left++].await() },
            )
        }
        runCurrent()
        leaves[0].complete(Unit)
        advanceUntilIdle()
        (tries.size to cancelled) shouldBe (1 to 0)
        tries.last().value = InstallStep.Installing
        leaves[1].complete(Unit)
        advanceUntilIdle()
        (tries.size to cancelled) shouldBe (2 to 1)
        // The one before no longer counts
        tries.first().value = InstallStep.Idle
        runCurrent()
        result shouldBe null
        tries.last().value = InstallStep.Installed
        job.join()
        result shouldBe InstallStep.Installed
    }
}
