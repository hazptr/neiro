package neiro.reader

import io.kotest.matchers.shouldBe
import io.mockk.mockk
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import java.io.File

class HighQualityCheckTest {

    @TempDir
    lateinit var folder: File

    private class FakeGpu(
        private val vulkan: Boolean = true,
        private val onStart: () -> Boolean = { true },
    ) : HighQualityCheck.Gpu {
        var starts = 0

        override fun hasVulkan() = vulkan

        override fun start(): Boolean {
            starts++
            return onStart()
        }
    }

    /** The app started again. */
    private fun start(gpu: FakeGpu = FakeGpu(), version: String = "system 60.10") =
        HighQualityCheck(File(folder, "check"), version, gpu)

    private fun check(gpu: FakeGpu, version: String = "system 60.10") = start(gpu, version).canRun()

    @Test
    fun `on where the renderer works, asked once`() {
        val gpu = FakeGpu()
        repeat(3) { check(gpu) shouldBe true }
        gpu.starts shouldBe 1
    }

    @Test
    fun `off where it doesn't, asked once`() {
        val gpu = FakeGpu { false }
        repeat(3) { check(gpu) shouldBe false }
        gpu.starts shouldBe 1
    }

    @Test
    fun `a device without Vulkan 1_1 is never tried`() {
        val gpu = FakeGpu(vulkan = false)
        repeat(2) { check(gpu) shouldBe false }
        gpu.starts shouldBe 0
    }

    @Test
    fun `off after the driver took the app down`() {
        assertThrows<IllegalStateException> { check(FakeGpu { error("driver") }) }
        val gpu = FakeGpu()
        check(gpu) shouldBe false
        gpu.starts shouldBe 0
    }

    @Test
    fun `another system or renderer is asked again`() {
        check(FakeGpu { false }) shouldBe false
        check(FakeGpu(), version = "updated 60.10") shouldBe true
        assertThrows<IllegalStateException> { check(FakeGpu { error("driver") }, version = "updated 61") }
        check(FakeGpu(), version = "updated 61") shouldBe false
        check(FakeGpu(), version = "updated 62") shouldBe true
    }

    @Test
    fun `not tried when that can't be noted`() {
        val gpu = FakeGpu()
        HighQualityCheck(File(folder, "missing/check"), "system", gpu).canRun() shouldBe false
        gpu.starts shouldBe 0
    }

    @Test
    fun `off after the app went down before the first page`() {
        start().draw("reader")
        check(FakeGpu()) shouldBe false
        check(FakeGpu()) shouldBe false
        // Another renderer may do better
        check(FakeGpu(), version = "system 61") shouldBe true
    }

    @Test
    fun `a reader closed or in the background before its first page isn't a crash`() {
        val app = start()
        repeat(2) {
            app.draw("reader")
            app.canRun() shouldBe true
            app.stop("reader")
        }
        // Drawn too late to count
        app.drew("reader") shouldBe false
        check(FakeGpu()) shouldBe true

        // Not settled yet: the next reader is watched again
        start().draw("reader")
        check(FakeGpu()) shouldBe false
    }

    @Test
    fun `settled by the first page`() {
        val app = start()
        app.draw("reader")
        app.drew("reader") shouldBe true
        app.stop("reader")
        app.draw("next reader")
        val gpu = FakeGpu()
        check(gpu) shouldBe true
        gpu.starts shouldBe 0
    }

    @Test
    fun `the last reader closing doesn't speak for the next one`() {
        val app = start()
        app.draw("last")
        app.draw("next")
        app.stop("last")
        app.drew("last") shouldBe false
        check(FakeGpu()) shouldBe false
    }

    @Test
    fun `a reader is never watched where it's off`() {
        val app = start(FakeGpu { false })
        app.draw("reader")
        app.drew("reader") shouldBe false
        check(FakeGpu()) shouldBe false
    }

    @Test
    fun `a choice made by hand stays, and only that is stored`() {
        val stored = InMemoryPreferenceStore().getBoolean("hq", false)
        val works = HighQualityPreference(stored, start())
        works.get() shouldBe true
        works.isSet() shouldBe false
        stored.isSet() shouldBe false

        // Went down
        start().draw("reader")
        val broken = HighQualityPreference(stored, start())
        broken.get() shouldBe false
        stored.isSet() shouldBe false

        broken.set(true)
        broken.get() shouldBe true
        works.set(false)
        works.get() shouldBe false

        works.delete()
        works.get() shouldBe true
        stored.isSet() shouldBe false
    }

    @Test
    fun `a reader picked by hand isn't watched`() {
        val stored = InMemoryPreferenceStore().getBoolean("hq", false)
        val preference = HighQualityPreference(stored, start())
        preference.set(true)
        preference.trial(mockk(), mockk(), isReader = true) shouldBe null
    }
}
