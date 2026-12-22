package neiro.settings

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class NewSettingTest {

    @Test
    fun `settings are new until their version was seen`() {
        val newest = NewSetting.entries.maxOf { it.since }
        NewSetting.after(0) shouldBe NewSetting.entries
        NewSetting.after(newest - 1) shouldBe NewSetting.entries.filter { it.since == newest }
        NewSetting.after(newest) shouldBe emptyList()
    }
}
