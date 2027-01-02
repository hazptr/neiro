package neiro.trackers

import kotlinx.coroutines.flow.Flow
import tachiyomi.domain.manga.model.MangaTracker

/** A site that keeps lists of what its users read. What it says here needs no request. */
interface Tracker {
    val id: Long

    /** The site, null for one that links series by itself. */
    val site: MangaTracker?
    val name: String

    /** Whether an entry on it can be private. */
    val canBePrivate: Boolean
    val isLoggedIn: Boolean

    /** Tells the login there from another, also from one of the same user. 0 without one. */
    val login: Int

    /** [login], at once and each time it may be another. */
    val logins: Flow<Int>

    /** The user's name there, empty where it isn't known. */
    val account: String
    fun logOut()
}

const val ANIME_PLANET = 1001L

/** The site of the tracker with [id], when series can be looked up on it by the ids sources give. */
fun siteOf(id: Long): MangaTracker? = SITES[id]

/** All but [ANIME_PLANET] are Mihon's numbers. */
private val SITES = mapOf(
    1L to MangaTracker.MyAnimeList,
    2L to MangaTracker.AniList,
    3L to MangaTracker.Kitsu,
    4L to MangaTracker.Shikimori,
    5L to MangaTracker.Bangumi,
    7L to MangaTracker.MangaUpdates,
    10L to MangaTracker.Hikka,
    11L to MangaTracker.MangaBaka,
    12L to MangaTracker.Comick,
    ANIME_PLANET to MangaTracker.AnimePlanet,
)
