package neiro.settings

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class NewSettingTest {

    private val newest = NewSetting.entries.maxOf { it.since }

    @Test
    fun `settings are new until their version was seen`() {
        NewSetting.after { 0 } shouldBe NewSetting.entries
        NewSetting.after { newest - 1 } shouldBe NewSetting.entries.filter { it.since == newest }
        NewSetting.after { newest } shouldBe emptyList()
    }

    @Test
    fun `a page that was seen leaves the other's settings new`() {
        SettingsPage.entries.forEach { seen ->
            NewSetting.after { if (it == seen) newest else 0 } shouldBe NewSetting.entries.filter { it.page != seen }
        }
    }
}
