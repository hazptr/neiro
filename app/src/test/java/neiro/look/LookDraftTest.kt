package neiro.look

import eu.kanade.domain.ui.UiPreferences
import eu.kanade.domain.ui.model.AppTheme
import eu.kanade.domain.ui.model.ThemeMode
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore

class LookDraftTest {

    private val preferences = UiPreferences(InMemoryPreferenceStore())

    private fun isSet() = with(preferences) { listOf(appTheme, themeDarkAmoled, themeMode).map { it.isSet() } }

    @Test
    fun `stores only what was picked`() {
        LookDraft(mode = ThemeMode.DARK).storeIn(preferences)
        isSet() shouldBe listOf(false, false, true)
        preferences.themeMode.get() shouldBe ThemeMode.DARK
    }

    @Test
    fun `a theme picked counts as picked, also the one there is without`() {
        val usual = preferences.appTheme.get()
        LookDraft(theme = usual).storeIn(preferences)
        isSet() shouldBe listOf(true, false, false)
        preferences.appTheme.get() shouldBe usual
    }

    @Test
    fun `stores all of it`() {
        LookDraft(AppTheme.TAKO, ThemeMode.LIGHT, isBlack = true).storeIn(preferences)
        preferences.appTheme.get() shouldBe AppTheme.TAKO
        preferences.themeMode.get() shouldBe ThemeMode.LIGHT
        preferences.themeDarkAmoled.get() shouldBe true
    }
}
