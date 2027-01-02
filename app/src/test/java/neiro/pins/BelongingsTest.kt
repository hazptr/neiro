package neiro.pins

import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import neiro.data.db.NeiroTables
import neiro.library.SeriesKey
import neiro.series.SeriesSettings
import neiro.series.SeriesSettings.Slot
import neiro.series.SeriesSettingsBackup
import org.junit.jupiter.api.Test
import java.lang.reflect.Modifier

/** Everything kept of a series is among the [EVERYTHING] that the tests of what goes along with it compare. */
class BelongingsTest {

    private val settings = SETTINGS + LOCKED + TRACKING.filterKeys { it.startsWith("track") }

    @Test
    fun `a new setting of a series says what becomes of it`() {
        val names = SeriesSettings::class.java.declaredFields
            .filter {
                Modifier.isStatic(it.modifiers) && Modifier.isPublic(it.modifiers) &&
                    it.type == String::class.java
            }
            .map { it.get(null) as String }
        withClue("SETTINGS, LOCKED and TRACKING in Belongings.kt") { settings.keys shouldBe names.toSet() }
    }

    @Test
    fun `a new table says what it has of a series`() {
        withClue("KEPT_IN and NOT_KEPT in Belongings.kt") {
            KEPT_IN.keys + NOT_KEPT.keys shouldBe NeiroTables.all.map { it.name }.toSet()
        }
        (KEPT_IN.values.flatten() - EVERYTHING).shouldBeEmpty()
    }

    @Test
    fun `a backup has every setting as it was, but the picks, which go with the chapters`() {
        val key = SeriesKey(OLD_SOURCE, "/1")
        val text = SeriesSettingsBackup.encode(settings.mapKeys { (name, _) -> Slot(key, name) })
        val rows = SeriesSettingsBackup.decode(text).shouldNotBeNull()
        rows.map { it.key }.distinct() shouldBe listOf(key)
        rows.associate { it.name to it.value } shouldBe settings
    }
}
