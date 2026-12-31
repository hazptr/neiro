package neiro.track

/**
 * When a series' page may ask by itself: only one that nobody has done anything on since it was opened, or since the
 * series was added there. If it can't then, it waits for the next opening.
 */
internal class AskMoment(private val touches: Touches) {
    private var since = touches.count
    private var isOutside = false
    private var isOver = false

    /** The page shows [state] now. */
    fun follow(state: TrackState?) {
        if (state == TrackState.Nothing) {
            isOutside = true
        } else if (state != null && isOutside) {
            // The tap that added it was one too
            isOutside = false
            isOver = false
            since = touches.count
        }
    }

    /** [isAlone]: nothing is over the page, and nothing on it is selected. */
    fun isNow(isAlone: Boolean, scrolled: Float): Boolean {
        if (!isAlone || !touches.isUntouched(since, scrolled)) isOver = true
        return !isOver
    }
}
