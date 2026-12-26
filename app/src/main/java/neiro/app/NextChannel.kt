package neiro.app

import eu.kanade.tachiyomi.BuildConfig
import tachiyomi.domain.release.interactor.GetApplicationRelease

/** Neiro Next, the test channel: an app of its own whose builds are numbered and released as `next-<number>`. */
object NextChannel {
    val isNext get() = BuildConfig.NEXT_BUILD > 0

    val tag get() = "next-${BuildConfig.NEXT_BUILD}"

    val versionName get() = "build ${BuildConfig.NEXT_BUILD} (v${BuildConfig.VERSION_NAME.substringBefore('-')})"

    /** Next is checked the way Mihon checks its nightlies: by build number, among releases of their own. */
    fun updateArguments(repository: String, forceCheck: Boolean): GetApplicationRelease.Arguments? {
        if (!isNext) return null
        return GetApplicationRelease.Arguments(
            isFoss = false,
            isNightly = true,
            commitCount = BuildConfig.NEXT_BUILD,
            versionName = BuildConfig.VERSION_NAME,
            repository = repository,
            forceCheck = forceCheck,
        )
    }
}
