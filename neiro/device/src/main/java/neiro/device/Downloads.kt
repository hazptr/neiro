package neiro.device

import android.view.accessibility.AccessibilityNodeInfo
import org.junit.Test

/** Chapters that come whole, and no page twice, though the app is stopped, the connection lost and the app ended. */
class Downloads : Check() {

    @Test
    fun goOn() {
        install(handed("new"))
        fill()
        openChapters()
        site.give(2)
        for (chapter in CHAPTERS) tap("Download", beside = chapter)
        seeHalfWay()
        // The site hangs up. The app asks again two seconds later, and has written down by then what was queued
        site.give(4)
        seeHalfWay()

        shell("am force-stop $app")
        site.give(4)
        start()
        seeHalfWay()

        if (handed("connection") == "true") {
            try {
                loseConnection()
            } finally {
                shell("svc wifi enable")
            }
        }
        site.give(Int.MAX_VALUE)
        val all = CHAPTERS.indices.flatMap { index ->
            (1..Site.STRIP_PAGES).map { "treasure-island/${index + 2}/$it.png" }
        }
        until("get all pages") { Unit.takeIf { site.given.size >= all.size } }
        check(site.given.sorted() == all.sorted()) { "Not each page was given once: ${site.given}" }

        site.isGone = true
        start()
        openChapters()
        until("see all of them downloaded") { Unit.takeIf { find("Downloaded")?.size == CHAPTERS.size } }
        for (chapter in CHAPTERS) {
            tap(chapter)
            val _ = until("see a page of $chapter") { seen() }
            device.pressBack()
        }
    }

    /** In the background, with the queue in front, and in the background again, from where nobody opens the app. */
    private fun loseConnection() {
        endInBackground()
        tap(WAITING, of = NOTIFICATIONS)
        see("Download queue")
        see(WAITING)
        reconnect()
        seeNo(WAITING)

        disconnect()
        see(WAITING)
        reconnect()

        endInBackground()
        // Closes the notifications
        device.pressHome()
    }

    /** Leaves the notifications open. */
    private fun endInBackground() {
        device.pressHome()
        disconnect()
        check(device.openNotification())
        // By then the app has asked Android to start it again. Ended before, it would go on half a minute later
        val _ = until("see that the app waits in the notifications") {
            // It may be below others. Not by a swipe, which would close them if there are few
            front()?.shown()?.find { it.viewIdResourceName == "$NOTIFICATIONS:id/notification_stack_scroller" }
                ?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            find(WAITING, of = NOTIFICATIONS)?.firstOrNull()
        }
        // As Android does when it needs the memory. It leaves an app alone that still downloads
        until("have Android end the app") {
            shell("am kill $app")
            Unit.takeIf { device.executeShellCommand("pidof $app").isBlank() }
        }
    }

    private fun openChapters() {
        tap("Library")
        tap("At sea")
        tap("Treasure Island")
        tap("Chapters ›")
    }

    /** All pages the app loads at once. So those before them are kept, and not asked for again. */
    private fun seeHalfWay() = until("see $AT_ONCE pages half way") { Unit.takeIf { site.halfWay == AT_ONCE } }

    /** So that it gets on into the next chapter. */
    private fun reconnect() {
        site.give(16)
        shell("svc wifi enable")
        seeHalfWay()
    }

    /** The app waits for Wi-Fi. `scripts/check-device` turns both back on, if they were. */
    private fun disconnect() {
        shell("svc wifi disable")
        shell("svc data disable")
    }

    private fun shell(line: String) {
        val _ = device.executeShellCommand(line)
    }

    private companion object {
        val CHAPTERS = listOf("Black Dog Appears", "The Black Spot", "The Sea-Chest")

        /** With a VPN that is still there it is Wi-Fi. */
        const val WAITING = "Waiting for (a connection|Wi-Fi)"
        const val NOTIFICATIONS = "com.android.systemui"
        const val AT_ONCE = 5
    }
}
