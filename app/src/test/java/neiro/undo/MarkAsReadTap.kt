package neiro.undo

import android.content.Context
import android.content.Intent
import eu.kanade.tachiyomi.BuildConfig
import eu.kanade.tachiyomi.data.notification.NotificationReceiver
import io.mockk.every
import io.mockk.mockk
import io.mockk.spyk
import mihon.app.di.AppGraph
import mihon.core.metro.GraphProvider

/**
 * Taps Mark as read on a notification of the series [mangaId] about the chapters at [urls]. The receiver is made as
 * Android makes it, which its constructor here can't, and gets each of its parts from [parts].
 */
internal fun tapMarkAsRead(mangaId: Long, urls: List<String>, parts: List<Any>) {
    val unsafe = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }[null]
    val made = unsafe.javaClass.getMethod("allocateInstance", Class::class.java)
        .invoke(unsafe, NotificationReceiver::class.java) as NotificationReceiver
    NotificationReceiver::class.java.declaredFields.forEach { field ->
        field.isAccessible = true
        parts.firstOrNull(field.type::isInstance)?.let { field.set(made, it) }
    }
    val receiver = spyk(made) { every { goAsync() } returns mockk(relaxed = true) }

    val app = mockk<Context>(moreInterfaces = arrayOf(GraphProvider::class)) {
        every { (this@mockk as GraphProvider<*>).graph } returns mockk<AppGraph>(relaxed = true)
    }
    val context = mockk<Context> { every { applicationContext } returns app }
    val intent = mockk<Intent> {
        every { action } returns "${BuildConfig.APPLICATION_ID}.NotificationReceiver.MARK_AS_READ"
        every { getIntExtra(any(), any()) } returns -1
        every { getLongExtra(any(), any()) } returns mangaId
        every { getStringArrayExtra(any()) } returns urls.toTypedArray()
    }
    receiver.onReceive(context, intent)
}
