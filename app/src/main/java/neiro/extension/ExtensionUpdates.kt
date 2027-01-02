package neiro.extension

import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.extension.model.InstallStep
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.onEmpty
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import neiro.setup.InstallPermission
import neiro.setup.awaitInstall
import neiro.setup.inTurn
import kotlin.time.Duration.Companion.seconds

/**
 * The extension updates the user asks for, one or all. [steps] has how far each package is, [refused] what may not be installed,
 * [updatingThemselves] what is being updated without the user.
 */
internal class ExtensionUpdates(
    private val manager: ExtensionManager,
    private val permission: InstallPermission,
    private val steps: MutableStateFlow<Map<String, InstallStep>>,
    private val refused: MutableStateFlow<Set<String>>,
    private val updatingThemselves: StateFlow<Set<String>>,
    private val install: suspend (Boolean, () -> Flow<InstallStep>, () -> Unit, (InstallStep) -> Unit) -> InstallStep =
        { asks, start, cancel, onStep -> awaitInstall(asks, start, cancel, onStep) },
) {
    /**
     * Updates [extensions] but those under way: first Neiro's own copies, which need no permission, then the others, one
     * by one where Android asks for each. One that fails or that the user says no to holds up none.
     */
    suspend fun run(extensions: List<Extension.Installed>) {
        val (shared, own) = extensions.filter { claim(it.pkgName) }.partition { it.isShared }
        own.inTurn(atOnce = AT_ONCE, act = ::update, then = ::settle)
        if (shared.isEmpty()) return
        val packages = shared.map { it.pkgName }.toSet()
        if (!permission.await(emptyList())) {
            refused.update { it + packages }
            steps.update { it + packages.associateWith { InstallStep.Error } }
            return
        }
        refused.update { it - packages }
        shared.inTurn(atOnce = if (permission.asksEachTime) 1 else AT_ONCE, act = ::update, then = ::settle)
    }

    private fun claim(pkgName: String): Boolean {
        fun isFree(step: InstallStep?) = step == null || step.isCompleted()
        return isFree(
            steps.getAndUpdate { if (isFree(it[pkgName])) it + (pkgName to InstallStep.Pending) else it }[pkgName],
        )
    }

    private suspend fun update(extension: Extension.Installed): InstallStep {
        // Its turn may come long after the tap
        val current = installed(extension.pkgName).first()
        if (current?.hasUpdate != true || current.pkgName in updatingThemselves.value) {
            return InstallStep.Idle
        }
        return install(
            permission.asksEachTime && current.isShared,
            { manager.updateExtension(current).onEmpty { emit(InstallStep.Idle) } },
            { manager.cancelInstallUpdateExtension(current) },
            { step -> if (!step.isCompleted()) steps.update { it + (current.pkgName to step) } },
        )
    }

    private suspend fun settle(extension: Extension.Installed, result: InstallStep) {
        val pkgName = extension.pkgName
        if (result == InstallStep.Installed) {
            // Until the new one is loaded, the old one still has its update
            val _ = withTimeoutOrNull(10.seconds) { installed(pkgName).first { it?.hasUpdate != true } }
        }
        steps.update { if (result == InstallStep.Error) it + (pkgName to result) else it - pkgName }
    }

    private fun installed(pkgName: String): Flow<Extension.Installed?> =
        combine(manager.loadedExtensionsFlow, manager.notLoadedExtensionsFlow) { loaded, notLoaded ->
            (loaded + notLoaded).find { it.pkgName == pkgName }
        }

    private companion object {
        const val AT_ONCE = 3
    }
}
