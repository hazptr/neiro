package neiro.reader

import io.kotest.matchers.shouldBe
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

    /** What the next start of the app decides. */
    private fun check(gpu: FakeGpu, version: String = "system 60.10") =
        HighQualityCheck(File(folder, "check"), version, gpu).canRun()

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
    fun `a choice made by hand stays, and only that is stored`() {
        val stored = InMemoryPreferenceStore().getBoolean("hq", false)
        var canRun = true
        val preference = HighQualityPreference(stored) { canRun }

        preference.get() shouldBe true
        stored.isSet() shouldBe false
        preference.isSet() shouldBe false
        canRun = false
        preference.get() shouldBe false
        stored.isSet() shouldBe false

        preference.set(true)
        preference.get() shouldBe true
        canRun = true
        preference.set(false)
        preference.get() shouldBe false
        stored.isSet() shouldBe true

        preference.delete()
        preference.get() shouldBe true
        stored.isSet() shouldBe false
    }
}
