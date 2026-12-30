package neiro.flows

import android.net.ConnectivityManager
import android.net.ConnectivityManager.NetworkCallback
import android.net.NetworkRequest
import android.os.Handler
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowConnectivityManager

/** Tells who starts listening how things are, as Android does and Robolectric doesn't: WorkManager waits for that. */
@Implements(ConnectivityManager::class)
class PhoneNetwork : ShadowConnectivityManager() {

    @Implementation
    override fun registerNetworkCallback(request: NetworkRequest?, callback: NetworkCallback?, handler: Handler?) {
        super.registerNetworkCallback(request, callback, handler)
        tell()
    }

    @Implementation
    override fun registerDefaultNetworkCallback(callback: NetworkCallback?, handler: Handler?) {
        super.registerDefaultNetworkCallback(callback, handler)
        tell()
    }

    private fun tell() = setNetworkCapabilities(activeNetwork, getNetworkCapabilities(activeNetwork))
}
