package neiro.flows

import eu.kanade.tachiyomi.BuildConfig
import eu.kanade.tachiyomi.data.track.anilist.dto.ALOAuth
import eu.kanade.tachiyomi.data.track.myanimelist.dto.MALOAuth
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import neiro.db.TestDatabase
import neiro.look.Look
import tachiyomi.core.common.preference.Preference.Companion.appStateKey
import tachiyomi.core.common.preference.Preference.Companion.privateKey
import java.io.File

/** The app's folder on the phone as a flow finds it, filled before the app starts. */
internal class Home(private val folder: File) {

    private val settings = LinkedHashMap<String, Any>()
    private val database = File(folder, "databases/tachiyomi.db")

    /** Setup is over. */
    fun isSetUp(look: Look = Look.LINE) {
        set(appStateKey("neiro_setup_done"), true)
        set(appStateKey("onboarding_complete"), true)
        set(appStateKey("neiro_look"), look.name)
        set(appStateKey("last_version_code"), BuildConfig.VERSION_CODE)
        // Packing them needs a library there is only for phones
        set("save_chapter_as_cbz", false)
        set("pref_download_only_over_wifi_key", false)
        ShelfSource.trusted.let { (key, value) -> set(key, value) }
    }

    /**
     * Logged in to AniList and MyAnimeList, or those of them in [to]; [tracksLibrary] and [asksMangaBaka] are the
     * answers to the two questions, null for one that wasn't asked.
     */
    fun isLoggedIn(tracksLibrary: Boolean?, asksMangaBaka: Boolean?, to: List<Long> = listOf(ANILIST, MYANIMELIST)) {
        if (ANILIST in to) login(ANILIST, Json.encodeToString(ALOAuth("token")))
        if (MYANIMELIST in to) {
            login(MYANIMELIST, Json.encodeToString(MALOAuth("again", "token", expiresIn = 1_000_000)))
        }
        tracksLibrary?.let { set("pref_neiro_track_library", to.joinToString(",", "{", "}") { id -> "\"$id\":$it" }) }
        asksMangaBaka?.let { set("pref_neiro_match_mangabaka", it) }
    }

    /** Logged in to Anime-Planet, and nowhere else. */
    fun isLoggedInToAnimePlanet() {
        login(ANIMEPLANET, "")
        set(privateKey("pref_mangasync_password_$ANIMEPLANET"), "abc1")
        set("pref_neiro_track_library", """{"$ANIMEPLANET":false}""")
        set("pref_neiro_match_mangabaka", false)
    }

    /** The app has him logged in to [tracker], with what it stores as his [name] and [password] there. */
    fun isLoggedInTo(tracker: Long, name: String, password: String) {
        set(privateKey("pref_mangasync_username_$tracker"), name)
        set(privateKey("pref_mangasync_password_$tracker"), password)
    }

    /** The [series], by its place in the library, is tracked there as [entry]. */
    fun isOnAnimePlanet(series: Long, entry: Long, comic: Comic) =
        onDatabase { track(it, series, ANIMEPLANET, entry, comic) }

    /** He turned off that series ask by themselves whether to be tracked. */
    fun neverAsksToTrack() = set("pref_neiro_ask_to_track", false)

    private fun login(tracker: Long, token: String) {
        set(privateKey("pref_mangasync_username_$tracker"), "7")
        set(privateKey("pref_mangasync_password_$tracker"), "token")
        set(privateKey("track_token_$tracker"), token)
    }

    fun set(key: String, value: Any) {
        settings[key] = value
        val lines = settings.map { (name, value) ->
            when (value) {
                is Boolean -> """<boolean name="$name" value="$value" />"""
                is Int -> """<int name="$name" value="$value" />"""
                is Set<*> -> """<set name="$name">${value.joinToString("") { "<string>$it</string>" }}</set>"""
                else -> """<string name="$name">${"$value".replace("&", "&amp;").replace("<", "&lt;")}</string>"""
            }
        }
        File(folder, "shared_prefs/${BuildConfig.APPLICATION_ID}_preferences.xml")
            .apply { parentFile!!.mkdirs() }
            .writeText("<map>\n${lines.joinToString("\n")}\n</map>")
    }

    /** Series in the library, from [ShelfSource], each with [chapters] of which [read] are read. */
    fun library(vararg titles: String, chapters: Int = 5, read: Int = 3) =
        library(titles.map { Comic(it, 0, 0) }, chapters, read)

    fun library(comics: List<Comic>, chapters: Int = 5, read: Int = 3) = onDatabase { db ->
        val now = System.currentTimeMillis()
        db.database.transaction {
            comics.forEachIndexed { at, comic ->
                val id = at + 1L
                val ids = when {
                    comic.isNamed -> """{"anilist":"${comic.anilist}","myanimelist":"${comic.myanimelist}"}"""
                    comic.isHalfNamed -> """{"myanimelist":"${comic.myanimelist}"}"""
                    else -> "{}"
                }
                db.manga(id, "/$id", ShelfSource.ID, favorite = true)
                db.exec(
                    """
                    UPDATE manga SET remote_title = ?, remote_trackers = ?, remote_memo = CAST('{}' AS BLOB),
                        remote_language = 'en'
                    WHERE id = ?
                    """,
                    comic.title,
                    ids,
                    id,
                )
                if (comic.by != null) db.exec("UPDATE manga SET remote_author = ? WHERE id = ?", comic.by, id)
                if (comic.banner != null) db.exec("UPDATE manga SET remote_banner = ? WHERE id = ?", comic.banner, id)
                if (comic.cover != null) {
                    db.exec("UPDATE manga SET remote_cover = ? WHERE id = ?", Sites.coverOf(comic.cover), id)
                }
                if (comic.listed != null) {
                    track(db, id, ANILIST, comic.anilist, comic)
                    track(db, id, MYANIMELIST, comic.myanimelist, comic)
                }
                (1..chapters).forEach { number ->
                    val chapter = id * 100 + number
                    db.chapter(chapter, id)
                    db.exec(
                        """
                        UPDATE chapter SET remote_url = ?, remote_name = ?, remote_number = ?, remote_order = ?,
                            remote_memo = CAST('{}' AS BLOB), remote_language = 'en', user_read = ? WHERE id = ?
                        """,
                        "/$id/$number",
                        "Chapter $number",
                        "$number",
                        chapters - number,
                        if (number <= read) 1 else 0,
                        chapter,
                    )
                }
                if (comic.readAgo != null) {
                    db.exec(
                        "INSERT INTO history(manga_id, chapter_id, read_at, read_duration) VALUES (?, ?, ?, 0)",
                        id,
                        id * 100 + read,
                        now - comic.readAgo.inWholeMilliseconds,
                    )
                }
            }
        }
    }

    /** A category with the series in these places of the library, the first being 1. */
    fun category(id: Long, name: String, vararg series: Long) = onDatabase { db ->
        db.category(id, name)
        series.forEach { db.exec("INSERT INTO manga_category(manga_id, category_id) VALUES (?, ?)", it, id) }
    }

    private suspend fun track(db: TestDatabase, series: Long, tracker: Long, entry: Long, comic: Comic) = db.exec(
        """
        INSERT INTO manga_track(manga_id, tracker_id, remote_id, remote_url, library_id, title, last_read_chapter,
            total_chapters, last_read_volume, total_volumes, status, score)
        VALUES (?, ?, ?, '', ?, ?, ?, 0, 0, 0, 1, 0)
        """,
        series,
        tracker,
        entry,
        entry,
        comic.title,
        comic.listed ?: 0,
    )

    /** An extension store at [Sites.STORE], which can't be reached. */
    fun store() = onDatabase { db ->
        db.exec(
            """
            INSERT INTO extension_store(index_url, name, badge_label, signing_key, contact_website, is_legacy)
            VALUES ('https://${Sites.STORE}/index.pb', 'Store', 'S', '', '', 0)
            """,
        )
    }

    fun onDatabase(block: suspend (TestDatabase) -> Unit) = runBlocking {
        TestDatabase(database.apply { parentFile!!.mkdirs() }).use { block(it) }
    }

    /** What the database has for [sql]. */
    fun rows(sql: String, columns: Int = 1) = runBlocking { TestDatabase(database).use { it.rows(sql, columns) } }

    companion object {
        const val MYANIMELIST = 1L
        const val ANILIST = 2L
        const val ANIMEPLANET = 1001L
    }
}
