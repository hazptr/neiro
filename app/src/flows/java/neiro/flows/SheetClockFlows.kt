package neiro.flows

import neiro.look.Look
import org.junit.Assert.assertEquals

/** The clock over an open sheet: light in the dark, and dark in the light. The editor has the same sheet as all others. */
abstract class SheetClock(private val isDark: Boolean, private val look: Look) : Flow() {
    override val comics = listOf(Comic("Moby-Dick", 101, 201))

    override fun fill(home: Home) {
        home.isSetUp(look)
        home.set("pref_theme_mode_key", if (isDark) "DARK" else "LIGHT")
        home.library(comics)
    }

    override val parts = listOf<Phone.() -> Unit>({
        openPage("Moby-Dick")
        tap("More options")
        tap("Edit details")
        see("Summary")
        assertEquals("$look: a dark clock", !isDark, hasDarkClock())
    })
}

class SheetClockCutFlow : SheetClock(isDark = true, Look.CUT)

class SheetClockCutLightFlow : SheetClock(isDark = false, Look.CUT)
