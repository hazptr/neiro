package neiro.track

/** How a series stands with a tracker: it could be put there ([READY]), or the tracker hasn't got it ([MISSING]). */
enum class OnTracker { TRACKED, READY, MISSING, UNREACHED, LOGGED_OUT, REFUSED }
