package neiro.flows

import eu.kanade.domain.track.model.AutoTrackState
import neiro.flows.Sites.Companion.ANILIST
import neiro.flows.Sites.Companion.MYANIMELIST
import neiro.flows.Sites.Sent
import org.junit.Assert.assertEquals
import kotlin.time.Duration.Companion.minutes

/** The user has read all five chapters of a series that is on both lists. */
private fun Home.isUpToDate(comics: List<Comic>) {
    isSetUp()
    isLoggedIn(tracksLibrary = false, asksMangaBaka = false)
    // Else the next chapter isn't looked for before it is due
    set("library_update_manga_restriction", emptySet<String>())
    library(comics, read = 5)
}

private val ON_BOTH = listOf(Comic("Moby-Dick", 101, 201, listed = 5))

/**
 * Mark as read on the notification of a new chapter: with Always both lists follow, once, with the app open, closed and
 * offline; with Ask and Never they stay.
 */
class MarkAsReadFlow : Flow() {
    override val comics = ON_BOTH

    override fun fill(home: Home) = home.isUpToDate(comics)

    override val parts = listOf<Phone.() -> Unit>({
        tap("Library")
        see("Moby-Dick")
        update("/1", 6)
        markAsRead("/1")
        listsAre(at = 6)
        update("/1", 6, 7)
    }, {
        // The button starts the app
        markAsRead("/1", 7)
        listsAre(at = 7)

        update("/1", 6, 7, 8)
        connect(false)
        markAsRead("/1")
        until("chapter 8 read") { isRead(8) }
        clock.pass(10.minutes)
        assertEquals(2, sites.sent.count { it.progress > 6 })
    }, {
        see("Library")
        connect(true)
        listsAre(at = 8)
        goesNowhere(AutoTrackState.ASK, 9)
        goesNowhere(AutoTrackState.NEVER, 10)
    })

    private fun Phone.listsAre(at: Int) {
        until("chapter $at read") { isRead(at) }
        until("both lists at $at") { sites.sent.count { it.progress == at } == 2 }
        clock.pass(10.minutes)
        assertEquals(
            (6..at).flatMap {
                listOf(
                    Sent(ANILIST, 101, "CURRENT", it, isNew = false),
                    Sent(MYANIMELIST, 201, "reading", it, isNew = false),
                )
            },
            sites.sent.sortedWith(compareBy({ it.progress }, { it.site != ANILIST })),
        )
    }

    private fun Phone.goesNowhere(setting: AutoTrackState, chapter: Int) {
        val before = sites.sent.size
        graph.trackPreferences.autoUpdateTrackOnMarkRead.set(setting)
        update("/1", *(6..chapter).toList().toIntArray())
        markAsRead("/1")
        until("chapter $chapter read") { isRead(chapter) }
        clock.pass(10.minutes)
        assertEquals("$setting", before, sites.sent.size)
    }
}

/** With delete after marking on, Mark as read on the notification deletes the download, with the app open and closed. */
class MarkAsReadDeletesFlow : Flow() {
    override val comics = ON_BOTH

    override fun fill(home: Home) {
        home.isUpToDate(comics)
        home.set("download_new", true)
        home.set("pref_remove_after_marked_as_read_key", true)
    }

    override val parts = listOf<Phone.() -> Unit>({
        see("Library")
        update("/1", 6)
        until("chapter 6 downloaded") { downloads() == listOf("Chapter 6") }
        markAsRead("/1")
        until("chapter 6 deleted") { downloads().isEmpty() }
        update("/1", 6, 7)
        until("chapter 7 downloaded") { downloads() == listOf("Chapter 7") }
    }, {
        markAsRead("/1", 7)
        until("chapter 7 deleted") { downloads().isEmpty() }
        until("both lists at 7") { sites.sent.count { it.progress == 7 } == 2 }
    })
}

private fun Phone.isRead(chapter: Int) =
    home.rows("SELECT user_read FROM chapter WHERE remote_url = '/1/$chapter'") == listOf(listOf("1"))
