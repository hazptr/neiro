package neiro.device

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.content.getSystemService
import org.junit.Test

/** Chapters that come whole, and no page twice, though the app is stopped, the connection lost and the app ended. */
class Downloads : Check() {
    private val connections = checkNotNull(context.getSystemService<ConnectivityManager>())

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
        awaitWifi()
        val all = CHAPTERS.indices.flatMap { index ->
            (1..Site.STRIP_PAGES).map { "treasure-island/${index + 2}/$it.png" }
        }
        until("get all pages") { Unit.takeIf { site.given.size >= all.size } }
        check(site.given.sorted() == all.sorted()) { "Not each page was given once: ${site.given}" }

        site.isGone = true
        start()
        openChapters()
        until("see all of them downloaded") { Unit.takeIf { find("Downloaded")?.size == CHAPTERS.size } }
        // In the first one the library is at page 3
        for ((chapter, page) in CHAPTERS zip listOf(3, 1, 1)) {
            tap(chapter)
            val _ = until("see page $page of $chapter") { seen()?.takeIf { it.page == page } }
            device.pressBack()
        }
    }

    /**
     * Once the notification is tapped, once nobody opens the app. It is open before each loss: downloads that Android itself
     * started again never show that they wait (Android 15).
     */
    private fun loseConnection() {
        endInBackground()
        tap(WAITING, of = NOTIFICATIONS)
        see("Download queue")
        see(WAITING)
        // On into the next chapter
        site.give(16)
        shell("svc wifi enable")
        awaitWifi()
        seeHalfWay()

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

    /** What the app waits for too. Android first tries out where the connection leads. */
    private fun awaitWifi() = until("have Wi-Fi with internet back") {
        val network = connections.getNetworkCapabilities(connections.activeNetwork)
        Unit.takeIf {
            network?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true &&
                network.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }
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
