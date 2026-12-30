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
        ShelfSource.trusted.let { (key, value) -> set(key, value) }
    }

    /** Logged in to AniList and MyAnimeList; [tracksLibrary] and [asksMangaBaka] are the answers to the two questions. */
    fun isLoggedIn(tracksLibrary: Boolean, asksMangaBaka: Boolean) {
        login(ANILIST, Json.encodeToString(ALOAuth("token")))
        login(MYANIMELIST, Json.encodeToString(MALOAuth("again", "token", expiresIn = 1_000_000)))
        set("pref_neiro_track_library", """{"$ANILIST":$tracksLibrary,"$MYANIMELIST":$tracksLibrary}""")
        set("pref_neiro_match_mangabaka", asksMangaBaka)
    }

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
    fun library(vararg titles: String, chapters: Int = 5, read: Int = 3) = runBlocking {
        TestDatabase(database.apply { parentFile!!.mkdirs() }).use { db ->
            titles.forEachIndexed { at, title ->
                val id = at + 1L
                db.manga(id, "/$id", ShelfSource.ID, favorite = true)
                db.exec("UPDATE manga SET remote_title = ?, remote_memo = CAST('{}' AS BLOB) WHERE id = ?", title, id)
                (1..chapters).forEach { number ->
                    val chapter = id * 100 + number
                    db.chapter(chapter, id)
                    db.exec(
                        """
                        UPDATE chapter SET remote_url = ?, remote_name = ?, remote_number = ?, remote_order = ?,
                            remote_memo = CAST('{}' AS BLOB), user_read = ? WHERE id = ?
                        """,
                        "/$id/$number",
                        "Chapter $number",
                        "$number",
                        chapters - number,
                        if (number <= read) 1 else 0,
                        chapter,
                    )
                }
            }
        }
    }

    /** What the database has for [sql]. */
    fun rows(sql: String, columns: Int = 1) = runBlocking { TestDatabase(database).use { it.rows(sql, columns) } }

    companion object {
        const val MYANIMELIST = 1L
        const val ANILIST = 2L
    }
}
