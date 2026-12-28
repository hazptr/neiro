package neiro.look

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.VectorConverter
import io.kotest.matchers.floats.plusOrMinus
import io.kotest.matchers.ints.shouldBeLessThan
import io.kotest.matchers.shouldBe
import neiro.look.cut.CutEdges
import org.junit.jupiter.api.Test

class OpeningTest {

    @Test
    fun `nothing goes past its place`() {
        for (look in Look.entries) {
            val scheme = look.motion.scheme
            val specs = listOf<FiniteAnimationSpec<Float>>(
                scheme.defaultSpatialSpec(),
                scheme.fastSpatialSpec(),
                scheme.slowSpatialSpec(),
                scheme.fastEffectsSpec(),
            )
            for (spec in specs) (0..600).maxOf { spec.at(it) } shouldBe (1f plusOrMinus 0.001f)
        }
    }

    @Test
    fun `a sheet takes the look's time, and less to go`() {
        Look.entries.map { it.motion.scheme.defaultSpatialSpec<Float>().millis } shouldBe listOf(280, 240, 300)
        listOf(Look.LINE, Look.CUT).map { it.motion.scheme.fastEffectsSpec<Float>().millis } shouldBe listOf(200, 180)
        Look.MATERIAL.motion.scheme.fastEffectsSpec<Float>().millis shouldBeLessThan 200
    }

    @Test
    fun `a cut opens from nothing to past both corners`() {
        for (from in listOf(0f, 0.5f, 0.9f, 1f)) {
            val shut = CutEdges.of(width = 200f, lean = 40f, from = from, part = 0f)
            shut.start shouldBe shut.end
            CutEdges.of(width = 200f, lean = 40f, from = from, part = 1f) shouldBe CutEdges(-20f, 220f)
        }
    }

    @Test
    fun `at a side only the other edge moves`() {
        CutEdges.of(width = 200f, lean = 40f, from = 1f, part = 0.5f) shouldBe CutEdges(100f, 220f)
        CutEdges.of(width = 200f, lean = 40f, from = 0f, part = 0.5f) shouldBe CutEdges(-20f, 100f)
    }

    private fun FiniteAnimationSpec<Float>.at(millis: Int): Float = vectorize(Float.VectorConverter)
        .getValueFromNanos(millis * 1_000_000L, vector(0f), vector(1f), vector(0f)).value

    private val FiniteAnimationSpec<Float>.millis: Int
        get() = (
            vectorize(
                Float.VectorConverter,
            ).getDurationNanos(vector(0f), vector(1f), vector(0f)) / 1_000_000
            ).toInt()

    private fun vector(value: Float) = Float.VectorConverter.convertToVector(value)
}
