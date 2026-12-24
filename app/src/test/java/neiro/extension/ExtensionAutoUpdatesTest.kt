package neiro.extension

import eu.kanade.domain.base.BasePreferences.ExtensionInstaller
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class ExtensionAutoUpdatesTest {

    private fun unasked(installer: ExtensionInstaller, isAllowed: Boolean, isOwn: Boolean = true) =
        ExtensionAutoUpdates.installsUnasked(installer, isAllowed = { isAllowed }, isOwn = { isOwn })

    @Test
    fun `Android's installer updates on its own only while the app may install`() {
        unasked(ExtensionInstaller.PACKAGEINSTALLER, isAllowed = true) shouldBe true
        unasked(ExtensionInstaller.PACKAGEINSTALLER, isAllowed = false) shouldBe false
        unasked(ExtensionInstaller.PACKAGEINSTALLER, isAllowed = true, isOwn = false) shouldBe false
        unasked(ExtensionInstaller.LEGACY, isAllowed = true) shouldBe false
    }

    @Test
    fun `Private and Shizuku need no permission`() {
        unasked(ExtensionInstaller.PRIVATE, isAllowed = false, isOwn = false) shouldBe true
        unasked(ExtensionInstaller.SHIZUKU, isAllowed = false, isOwn = false) shouldBe true
    }
}
