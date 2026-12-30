package neiro.flows

import android.net.ConnectivityManager
import android.net.ConnectivityManager.NetworkCallback
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Handler
import android.os.Looper
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowConnectivityManager
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities

/** Wi-Fi, or nothing. Tells who starts listening how things are, as Robolectric doesn't: WorkManager waits for that. */
@Implements(ConnectivityManager::class)
class PhoneNetwork : ShadowConnectivityManager() {

    @Implementation
    override fun registerNetworkCallback(request: NetworkRequest?, callback: NetworkCallback?, handler: Handler?) {
        super.registerNetworkCallback(request, callback, handler)
        tell(callback, handler)
    }

    @Implementation
    override fun registerDefaultNetworkCallback(callback: NetworkCallback?, handler: Handler?) {
        super.registerDefaultNetworkCallback(callback, handler)
        tell(callback, handler)
    }

    /** Later, as Android does: WorkManager isn't listening yet while it signs up. */
    private fun tell(callback: NetworkCallback?, handler: Handler?) {
        (handler ?: Handler(Looper.getMainLooper())).post {
            val network = activeNetwork ?: return@post
            callback?.onAvailable(network)
            callback?.onCapabilitiesChanged(network, capabilities)
            callback?.onBlockedStatusChanged(network, false)
        }
    }

    @Implementation
    override fun getActiveNetwork(): Network? = if (isOnline) network else null

    @Implementation
    override fun getAllNetworks(): Array<Network> = listOfNotNull(activeNetwork).toTypedArray()

    /** The phone loses its connection, or has it again: [isUsable] once Android has reached the internet with it. */
    fun connect(isOnline: Boolean, isUsable: Boolean) {
        if (isOnline == PhoneNetwork.isOnline && isUsable == PhoneNetwork.isUsable) return
        val lost = network
        // Off and on again it is another one
        if (isOnline && !PhoneNetwork.isOnline) network = ShadowNetwork.newInstance(++count)
        PhoneNetwork.isOnline = isOnline
        PhoneNetwork.isUsable = isUsable
        networkCallbacks.forEach { if (isOnline) tell(it, null) else it.onLost(lost) }
    }

    @Implementation
    override fun getNetworkCapabilities(network: Network?): NetworkCapabilities? = capabilities

    private companion object {
        @Volatile
        var isOnline = true

        @Volatile
        var isUsable = true

        private var count = 100

        @Volatile
        var network: Network = ShadowNetwork.newInstance(count)
        val capabilities get() = if (isUsable) WIFI else NEW_WIFI

        /** Hidden in Android, but every request asks for it. */
        const val NOT_VCN_MANAGED = 28

        val WIFI = wifi(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        val NEW_WIFI = wifi()

        fun wifi(vararg more: Int): NetworkCapabilities = ShadowNetworkCapabilities.newInstance().also { wifi ->
            shadowOf(wifi).addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            listOf(
                NetworkCapabilities.NET_CAPABILITY_INTERNET,
                NetworkCapabilities.NET_CAPABILITY_NOT_METERED,
                NOT_VCN_MANAGED,
                *more.toTypedArray(),
            ).forEach { shadowOf(wifi).addCapability(it) }
        }
    }
}
