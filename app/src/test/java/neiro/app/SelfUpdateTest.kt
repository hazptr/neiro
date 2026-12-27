package neiro.app

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class SelfUpdateTest {
    private val release = "https://github.com/hazptr/neiro/releases/download/next-12"
    private val apk = "$release/neiro-arm64-v8a-next-12.apk"

    @Test
    fun `the profile is the release's, in the format Android reads`() {
        SelfUpdate.profileLink(apk, sdk = 30) shouldBe "$release/neiro-profile-29.dm"
        SelfUpdate.profileLink(apk, sdk = 31) shouldBe "$release/neiro-profile-31.dm"
        SelfUpdate.profileLink(apk, sdk = 37) shouldBe "$release/neiro-profile-31.dm"
    }

    @Test
    fun `no version takes it for its APK`() {
        val name = SelfUpdate.profileLink(apk, sdk = 31).substringAfterLast('/')
        listOf("-foss", "-arm64-v8a", "-armeabi-v7a", "-x86_64", "-x86").filter { it in name }.shouldBeEmpty()
    }
}
