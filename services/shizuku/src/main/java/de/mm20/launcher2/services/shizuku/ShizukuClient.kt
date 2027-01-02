package de.mm20.launcher2.services.shizuku

import android.content.ComponentName
import android.content.pm.PackageManager
import android.os.Bundle
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

enum class ShizukuStatus {
    NOT_RUNNING,
    UNSUPPORTED_PRE_V11,
    PERMISSION_REQUIRED,
    PERMISSION_DENIED_PERMANENTLY,
    READY,
}

enum class ShizukuPackageAction {
    SUSPEND,
    UNSUSPEND,
    FORCE_STOP,
}

enum class ShizukuFailureReason {
    NOT_RUNNING,
    UNSUPPORTED_PRE_V11,
    PERMISSION_REQUIRED,
    SECURITY_DENIED,
    HIDDEN_API_BLOCKED,
    PACKAGE_FAILED,
    REMOTE_ERROR,
}

sealed class ShizukuOperationResult {
    data class Success(val detail: String = "") : ShizukuOperationResult()
    data class Failure(
        val reason: ShizukuFailureReason,
        val message: String,
        val cause: Throwable? = null,
    ) : ShizukuOperationResult()
}

interface ShizukuClient {
    val status: StateFlow<ShizukuStatus>

    fun refreshStatus(): ShizukuStatus

    fun requestPermission(requestCode: Int): Boolean

    suspend fun startHiddenActivity(
        component: ComponentName,
        extras: Bundle? = null,
        allowedComponents: Set<String>,
    ): ShizukuOperationResult

    suspend fun startHiddenActivity(
        flattenedComponent: String,
        extras: Bundle? = null,
        allowedComponents: Set<String>,
    ): ShizukuOperationResult

    suspend fun setPackageSuspended(
        packageName: String,
        suspended: Boolean,
        allowedPackages: Set<String>,
        allowedActions: Set<ShizukuPackageAction> = setOf(
            if (suspended) ShizukuPackageAction.SUSPEND else ShizukuPackageAction.UNSUSPEND
        ),
    ): ShizukuOperationResult

    suspend fun forceStopPackage(
        packageName: String,
        allowedPackages: Set<String>,
        allowedActions: Set<ShizukuPackageAction> = setOf(ShizukuPackageAction.FORCE_STOP),
    ): ShizukuOperationResult
}

internal class ShizukuClientImpl(
    private val backend: ShizukuBackend = RikkaShizukuBackend(),
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ShizukuClient {

    private val _status = MutableStateFlow(ShizukuStatus.NOT_RUNNING)
    override val status: StateFlow<ShizukuStatus> = _status.asStateFlow()

    init {
        try {
            backend.addBinderReceivedListenerSticky { refreshStatus() }
            backend.addBinderDeadListener { _status.value = ShizukuStatus.NOT_RUNNING }
            backend.addRequestPermissionResultListener { _, _ -> refreshStatus() }
        } catch (_: Throwable) {
            // Leave status as NOT_RUNNING when Shizuku provider isn't active (e.g. unit tests / unconfigured host).
        }
        refreshStatus()
    }

    override fun refreshStatus(): ShizukuStatus {
        val current = computeStatus()
        _status.value = current
        return current
    }

    override fun requestPermission(requestCode: Int): Boolean {
        val current = refreshStatus()
        if (current != ShizukuStatus.PERMISSION_REQUIRED) {
            return current == ShizukuStatus.READY
        }
        return try {
            backend.requestPermission(requestCode)
            true
        } catch (_: Throwable) {
            refreshStatus()
            false
        }
    }

    override suspend fun startHiddenActivity(
        component: ComponentName,
        extras: Bundle?,
        allowedComponents: Set<String>,
    ): ShizukuOperationResult {
        val (pkg, cls) = ShizukuValidator.requireAllowedComponent(
            packageName = component.packageName,
            className = component.className,
            allowedComponents = allowedComponents,
        )
        return executeWhenReady {
            backend.startHiddenActivity(pkg, cls, extras)
        }
    }

    override suspend fun startHiddenActivity(
        flattenedComponent: String,
        extras: Bundle?,
        allowedComponents: Set<String>,
    ): ShizukuOperationResult {
        val (rawPkg, rawCls) = ShizukuValidator.parseAndNormalizeComponent(flattenedComponent)
        val (pkg, cls) = ShizukuValidator.requireAllowedComponent(
            packageName = rawPkg,
            className = rawCls,
            allowedComponents = allowedComponents,
        )
        return executeWhenReady {
            backend.startHiddenActivity(pkg, cls, extras)
        }
    }

    override suspend fun setPackageSuspended(
        packageName: String,
        suspended: Boolean,
        allowedPackages: Set<String>,
        allowedActions: Set<ShizukuPackageAction>,
    ): ShizukuOperationResult {
        val requiredAction = if (suspended) {
            ShizukuPackageAction.SUSPEND
        } else {
            ShizukuPackageAction.UNSUSPEND
        }
        if (requiredAction !in allowedActions) {
            throw SecurityException("Shizuku action '$requiredAction' is not permitted")
        }
        val validPkg = ShizukuValidator.requireAllowedPackage(packageName, allowedPackages)
        return executeWhenReady {
            backend.setPackageSuspended(validPkg, suspended)
        }
    }

    override suspend fun forceStopPackage(
        packageName: String,
        allowedPackages: Set<String>,
        allowedActions: Set<ShizukuPackageAction>,
    ): ShizukuOperationResult {
        if (ShizukuPackageAction.FORCE_STOP !in allowedActions) {
            throw SecurityException("Shizuku action '${ShizukuPackageAction.FORCE_STOP}' is not permitted")
        }
        val validPkg = ShizukuValidator.requireAllowedPackage(packageName, allowedPackages)
        return executeWhenReady {
            backend.forceStopPackage(validPkg)
        }
    }

    private fun computeStatus(): ShizukuStatus {
        if (!backend.pingBinder()) return ShizukuStatus.NOT_RUNNING
        if (backend.isPreV11()) return ShizukuStatus.UNSUPPORTED_PRE_V11
        return if (backend.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
            ShizukuStatus.READY
        } else if (backend.shouldShowRequestPermissionRationale()) {
            ShizukuStatus.PERMISSION_DENIED_PERMANENTLY
        } else {
            ShizukuStatus.PERMISSION_REQUIRED
        }
    }

    private suspend fun executeWhenReady(
        block: () -> ShizukuOperationResult,
    ): ShizukuOperationResult {
        return when (val current = refreshStatus()) {
            ShizukuStatus.NOT_RUNNING -> ShizukuOperationResult.Failure(
                reason = ShizukuFailureReason.NOT_RUNNING,
                message = "Shizuku service is not running",
            )

            ShizukuStatus.UNSUPPORTED_PRE_V11 -> ShizukuOperationResult.Failure(
                reason = ShizukuFailureReason.UNSUPPORTED_PRE_V11,
                message = "Shizuku v11+ is required",
            )

            ShizukuStatus.PERMISSION_REQUIRED,
            ShizukuStatus.PERMISSION_DENIED_PERMANENTLY -> ShizukuOperationResult.Failure(
                reason = ShizukuFailureReason.PERMISSION_REQUIRED,
                message = "Shizuku permission has not been granted ($current)",
            )

            ShizukuStatus.READY -> withContext(dispatcher) {
                block()
            }
        }
    }
}
