package neiro.look

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class MenuGroundTest {

    @Test
    fun `in a look it is lighter than a dark page`() {
        for (look in listOf(Look.LINE, Look.CUT)) {
            isMenuLifted(look, darkColorScheme().surface) shouldBe true
            isMenuLifted(look, Color.Black) shouldBe true
        }
    }

    @Test
    fun `on a light page its shadow does`() {
        for (look in Look.entries) isMenuLifted(look, lightColorScheme().surface) shouldBe false
    }

    @Test
    fun `Material's keeps the theme's unless that is black`() {
        isMenuLifted(Look.MATERIAL, darkColorScheme().surface) shouldBe false
        isMenuLifted(Look.MATERIAL, Color.Black) shouldBe true
    }

    @Test
    fun `over a sheet it is a step lighter, where the sheet has groups`() {
        val ground = Color(0xFF222527)
        for (look in listOf(Look.CUT, Look.MATERIAL)) {
            liftedMenuGround(look, ground, Color.White, isOverSheet = false) shouldBe ground
            (liftedMenuGround(look, ground, Color.White, isOverSheet = true).red > ground.red + 0.05f) shouldBe true
        }
        liftedMenuGround(Look.LINE, ground, Color.White, isOverSheet = true) shouldBe ground
    }
}
