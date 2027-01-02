package neiro.track

/** Why a series isn't tracked. The user [REMOVED] or [SKIPPED] it, or its tracker [REFUSED] the entry, in its own words if it gave any. */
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
}
