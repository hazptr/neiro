package neiro.track

/**
 * Why a series isn't tracked. It is only [UNSURE] that the entry is that series ([Proof.isSure]), so the user has to say it. He [REMOVED]
 * or [SKIPPED] it, or its tracker [REFUSED] the entry, in its own words if it gave any.
 */
enum class NotTracked {
    SEVERAL_MATCHES,
    NO_MATCH,
    NO_LINKS,
    TRACKER_UNREACHED,
    MANGABAKA_UNREACHED,
    SOURCE_UNREACHED,
    LOGGED_OUT,
    REFUSED,
    REMOVED,
    SKIPPED,
    UNSURE,
}
