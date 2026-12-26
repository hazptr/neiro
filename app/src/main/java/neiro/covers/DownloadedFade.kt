package neiro.covers

import coil3.decode.DataSource
import coil3.request.ImageResult
import coil3.request.SuccessResult
import coil3.transition.CrossfadeTransition
import coil3.transition.Transition
import coil3.transition.TransitionTarget

/** Fades in pictures that were downloaded, in [durationMillis]; one already on the device is there as soon as it is read. */
class DownloadedFade(durationMillis: Int) : Transition.Factory {
    private val fade =
        if (durationMillis > 0) CrossfadeTransition.Factory(durationMillis) else Transition.Factory.NONE

    override fun create(target: TransitionTarget, result: ImageResult): Transition {
        val isStored = result is SuccessResult && result.dataSource == DataSource.DISK
        return (if (isStored) Transition.Factory.NONE else fade).create(target, result)
    }
}
