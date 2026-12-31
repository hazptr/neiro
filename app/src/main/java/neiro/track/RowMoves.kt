package neiro.track

import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** Tells whether the rows of a list only just moved by themselves: a tap then was meant for what stood there before. */
internal class RowMoves(private val clock: TimeSource = TimeSource.Monotonic) {
    private var places = emptyMap<Any, Int>()
    private var start = 0
    private var moved: TimeMark? = null

    val isJustNow: Boolean get() = moved?.let { it.elapsedNow() < BEFORE_A_TAP } == true

    /** The rows in sight are at [places] in the list, by their keys, and the list begins at [start]. */
    fun placed(places: Map<Any, Int>, start: Int) {
        val isMoved = start != this.start || places.any { (key, at) -> this.places[key].let { it != null && it != at } }
        if (isMoved && this.places.isNotEmpty()) moved = clock.markNow()
        this.places = places
        this.start = start
    }

    private companion object {
        /** Nobody sees something and taps on it any faster. */
        val BEFORE_A_TAP = 300.milliseconds
    }
}
