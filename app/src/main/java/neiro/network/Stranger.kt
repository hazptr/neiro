package neiro.network

import eu.kanade.tachiyomi.network.interceptor.CloudflareInterceptor
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.Proxy

/**
 * For an address that a backup may have brought, which may be anyone's: its site gets no cookies, also not from a WebView
 * that tries to pass a check, and nothing is asked in the user's own network, whatever name or redirect leads there.
 */
internal fun OkHttpClient.asStranger(): OkHttpClient = newBuilder()
    .cookieJar(CookieJar.NO_COOKIES)
    .apply { interceptors().removeAll { it is CloudflareInterceptor } }
    .addNetworkInterceptor { chain ->
        val route = chain.connection()!!.route()
        // A proxy may well be on the phone
        val isDirect = route.proxy.type() == Proxy.Type.DIRECT
        if (isDirect && isLocal(route.socketAddress.address)) throw IOException("In the user's own network")
        chain.proceed(chain.request())
    }
    .build()

/** Whether [address] is on this phone or in a network at home, one between the user's own devices included. */
internal fun isLocal(address: InetAddress): Boolean {
    val (first, second) = address.address.map { it.toInt() and 0xff }
    // 100.64.0.0/10 and fc00::/7, which Java doesn't know
    val isShared = if (address is Inet4Address) first == 100 && second in 64..127 else first and 0xfe == 0xfc
    return isShared || address.isLoopbackAddress || address.isAnyLocalAddress || address.isLinkLocalAddress ||
        address.isSiteLocalAddress
}
