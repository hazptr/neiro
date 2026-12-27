package neiro.library

import androidx.biometric.BiometricPrompt
import androidx.biometric.auth.startClass2BiometricOrCredentialAuthentication
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import eu.kanade.tachiyomi.util.system.AuthenticatorUtil
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Asks for the device's lock (biometric or screen lock) with [title], as Mihon's `AuthenticatorUtil.authenticate`
 * does; true when passed. The prompt closes when the calling coroutine is cancelled, so it never outlives the screen
 * that asked; turning the device cancels it, as the prompt would come back with nobody to answer.
 */
internal suspend fun FragmentActivity.askDeviceLock(title: String): Boolean = suspendCancellableCoroutine { cont ->
    val main = ContextCompat.getMainExecutor(this)
    AuthenticatorUtil.isAuthenticating = true
    val prompt = startClass2BiometricOrCredentialAuthentication(
        title = title,
        subtitle = null,
        confirmationRequired = true,
        executor = main,
        callback = object : AuthenticatorUtil.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(
                activity: FragmentActivity?,
                result: BiometricPrompt.AuthenticationResult,
            ) {
                super.onAuthenticationSucceeded(activity, result)
                if (cont.isActive) cont.resume(true)
            }

            override fun onAuthenticationError(activity: FragmentActivity?, errorCode: Int, errString: CharSequence) {
                super.onAuthenticationError(activity, errorCode, errString)
                // Closed because the caller went: nothing to say
                if (!cont.isActive) return
                activity?.toast(errString.toString())
                cont.resume(false)
            }
        },
    )
    // While the activity can still take the prompt away: once its state is saved it can't
    lifecycle.addObserver(
        object : LifecycleEventObserver {
            override fun onStateChanged(source: LifecycleOwner, event: Lifecycle.Event) {
                if (!cont.isActive) return lifecycle.removeObserver(this)
                if (isChangingConfigurations) cont.cancel()
            }
        },
    )
    cont.invokeOnCancellation {
        prompt.cancelAuthentication()
        AuthenticatorUtil.isAuthenticating = false
    }
}
