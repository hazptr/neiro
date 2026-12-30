package neiro.flows

import android.os.SystemClock
import org.junit.runners.model.FrameworkMethod
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.internal.bytecode.InstrumentationConfiguration
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Robolectric with `kotlin.time` on the test's clock too. It hands out the JVM's own Kotlin, which reads the real
 * time; here that one package is loaded with the app, where [WallClock] and Robolectric's `System.nanoTime` answer.
 */
class FlowRunner(type: Class<*>) : RobolectricTestRunner(type) {

    override fun createClassLoaderConfig(method: FrameworkMethod): InstrumentationConfiguration =
        super.createClassLoaderConfig(method).also { config ->
            val shared = InstrumentationConfiguration::class.java.getDeclaredField("packagesToNotAcquire")
            shared.isAccessible = true
            val all = shared.get(config) as Set<*>
            // By their first letters, as only prefixes can be told
            val others = (('a'..'z') + ('A'..'Z') - 't').map { "kotlin.$it" } + "kotlin.te"
            shared.set(config, all - "kotlin." + others)
        }
}

@Implements(value = Clock.System::class, isInAndroidSdk = false)
class WallClock {
    @Implementation
    fun now(): Instant = Instant.fromEpochMilliseconds(SystemClock.uptimeMillis())
}
