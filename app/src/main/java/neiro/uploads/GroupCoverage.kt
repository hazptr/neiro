package neiro.uploads

import androidx.compose.runtime.Immutable

/** How much of a series a group has: the chapters at [places] of its [total], those without a number last. */
@Immutable
data class GroupCoverage(val places: List<Int>, val total: Int) {

    val chapters: Int get() = places.size

    /** [places] as parts of the whole series, 0 to 1, neighbours as one. */
    val runs: List<ClosedFloatingPointRange<Float>> by lazy {
        neighbours(places).map { it.first.toFloat() / total..(it.last + 1f) / total }
    }

    companion object {
        /** [places], rising, with those next to each other as one. */
        internal fun neighbours(places: List<Int>): List<IntRange> {
            val runs = ArrayList<IntRange>()
            places.forEach { place ->
                val last = runs.lastOrNull()
                if (last != null && last.last == place - 1) {
                    runs[runs.lastIndex] = last.first..place
                } else {
                    runs += place..place
                }
            }
            return runs
        }

        /** "14, 87–90": [places], rising, each as its [number]. */
        internal fun ranges(places: List<Int>, number: (Int) -> String = Int::toString): String =
            neighbours(places).joinToString { run ->
                when (run.last - run.first) {
                    0 -> number(run.first)
                    1 -> "${number(run.first)}, ${number(run.last)}"
                    else -> "${number(run.first)}–${number(run.last)}"
                }
            }
    }
}
