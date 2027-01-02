package de.mm20.launcher2.services.termux

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

data class TermuxScriptRequest(
    val extensionId: String,
    val requestId: String,
    val scriptName: String,
    val arguments: List<String> = emptyList(),
    val background: Boolean = true,
    val label: String? = null,
    val description: String? = null,
    val timeoutMs: Long = TermuxConstants.DEFAULT_TIMEOUT_MS,
)

data class TermuxCommandResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val errCode: Int,
    val errmsg: String,
    val timedOut: Boolean = false,
    val stdoutTruncated: Boolean = false,
    val stderrTruncated: Boolean = false,
) {
    val isSuccess: Boolean
        get() = !timedOut && errCode == TermuxConstants.ERR_OK && exitCode == 0
}

data class TermuxExecutionEvent(
    val extensionId: String,
    val requestId: String,
    val scriptName: String,
    val result: TermuxCommandResult,
)

enum class TermuxFailureReason {
    TERMUX_NOT_INSTALLED,
    PERMISSION_DENIED,
    LIMIT_EXCEEDED,
    DISPATCH_ERROR,
}

sealed class TermuxDispatchResult {
    data class Dispatched(val requestId: String, val scriptPath: String) : TermuxDispatchResult()
    data class Failure(
        val reason: TermuxFailureReason,
        val message: String,
        val cause: Throwable? = null,
    ) : TermuxDispatchResult()
}

interface TermuxResultDispatcher {
    fun onResultReceived(token: String?, result: TermuxCommandResult): Boolean
}

interface TermuxBridge {
    val results: SharedFlow<TermuxExecutionEvent>

    fun isTermuxInstalled(): Boolean

    fun hasRunCommandPermission(): Boolean

    fun enqueueScript(
        request: TermuxScriptRequest,
        allowedScripts: Set<String>,
        allowBackground: Boolean = true,
        onComplete: ((TermuxCommandResult) -> Unit)? = null,
    ): TermuxDispatchResult

    suspend fun executeScript(
        request: TermuxScriptRequest,
        allowedScripts: Set<String>,
        allowBackground: Boolean = true,
    ): Pair<TermuxDispatchResult, TermuxCommandResult?>
}

internal interface TermuxIntentLauncher {
    fun isTermuxInstalled(): Boolean
    fun hasRunCommandPermission(): Boolean
    fun launch(
        scriptPath: String,
        arguments: Array<String>,
        request: TermuxScriptRequest,
        execution: PendingTermuxExecution,
    ): () -> Unit
}

internal class AndroidTermuxIntentLauncher(
    private val context: Context,
) : TermuxIntentLauncher {

    override fun isTermuxInstalled(): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    TermuxConstants.TERMUX_PACKAGE_NAME,
                    PackageManager.PackageInfoFlags.of(0),
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(TermuxConstants.TERMUX_PACKAGE_NAME, 0)
            }
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }

    override fun hasRunCommandPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            TermuxConstants.PERMISSION_RUN_COMMAND,
        ) == PackageManager.PERMISSION_GRANTED
    }

    override fun launch(
        scriptPath: String,
        arguments: Array<String>,
        request: TermuxScriptRequest,
        execution: PendingTermuxExecution,
    ): () -> Unit {
        val callbackIntent = Intent(context, TermuxResultReceiver::class.java).apply {
            action = TermuxConstants.ACTION_TERMUX_RESULT
            putExtra(TermuxConstants.EXTRA_EXECUTION_TOKEN, execution.token)
        }
        val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            execution.requestCode,
            callbackIntent,
            pendingFlags,
        )

        val runIntent = Intent().apply {
            component = ComponentName(
                TermuxConstants.TERMUX_PACKAGE_NAME,
                TermuxConstants.RUN_COMMAND_SERVICE_NAME,
            )
            action = TermuxConstants.ACTION_RUN_COMMAND
            putExtra(TermuxConstants.EXTRA_COMMAND_PATH, scriptPath)
            putExtra(TermuxConstants.EXTRA_ARGUMENTS, arguments)
            putExtra(TermuxConstants.EXTRA_WORKDIR, TermuxConstants.KLUZO_SCRIPTS_DIR)
            putExtra(TermuxConstants.EXTRA_BACKGROUND, request.background)
            if (!request.background) {
                putExtra(
                    TermuxConstants.EXTRA_SESSION_ACTION,
                    TermuxConstants.SESSION_ACTION_SWITCH_AND_OPEN,
                )
            }
            if (!request.label.isNullOrBlank()) {
                putExtra(TermuxConstants.EXTRA_COMMAND_LABEL, request.label)
            }
            if (!request.description.isNullOrBlank()) {
                putExtra(TermuxConstants.EXTRA_COMMAND_DESCRIPTION, request.description)
            }
            putExtra(TermuxConstants.EXTRA_PENDING_INTENT, pendingIntent)
        }

        try {
            ContextCompat.startForegroundService(context, runIntent)
        } catch (e: Throwable) {
            pendingIntent.cancel()
            throw e
        }

        return {
            try {
                pendingIntent.cancel()
            } catch (_: Throwable) {
            }
        }
    }
}

internal class TermuxBridgeImpl(
    private val launcher: TermuxIntentLauncher,
    private val registry: TermuxExecutionRegistry = TermuxExecutionRegistry(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : TermuxBridge, TermuxResultDispatcher {

    private val _results = MutableSharedFlow<TermuxExecutionEvent>(extraBufferCapacity = 32)
    override val results: SharedFlow<TermuxExecutionEvent> = _results.asSharedFlow()

    private val timeoutJobs = ConcurrentHashMap<String, Job>()
    private val cancelHooks = ConcurrentHashMap<String, () -> Unit>()

    override fun isTermuxInstalled(): Boolean = launcher.isTermuxInstalled()

    override fun hasRunCommandPermission(): Boolean = launcher.hasRunCommandPermission()

    override fun enqueueScript(
        request: TermuxScriptRequest,
        allowedScripts: Set<String>,
        allowBackground: Boolean,
        onComplete: ((TermuxCommandResult) -> Unit)?,
    ): TermuxDispatchResult {
        val validScript = TermuxScriptValidator.requireAllowedScript(
            request.scriptName,
            allowedScripts,
        )
        if (request.background && !allowBackground) {
            throw SecurityException(
                "Background execution is not permitted for script '$validScript'"
            )
        }
        val validArgs = TermuxScriptValidator.validateArguments(request.arguments)
        val scriptPath = TermuxScriptValidator.resolveScriptPath(validScript)
        val timeoutMs = request.timeoutMs.coerceIn(
            TermuxConstants.MIN_TIMEOUT_MS,
            TermuxConstants.MAX_TIMEOUT_MS,
        )

        if (!launcher.isTermuxInstalled()) {
            return TermuxDispatchResult.Failure(
                reason = TermuxFailureReason.TERMUX_NOT_INSTALLED,
                message = "Termux (${TermuxConstants.TERMUX_PACKAGE_NAME}) is not installed",
            )
        }
        if (!launcher.hasRunCommandPermission()) {
            return TermuxDispatchResult.Failure(
                reason = TermuxFailureReason.PERMISSION_DENIED,
                message = "Permission ${TermuxConstants.PERMISSION_RUN_COMMAND} has not been granted",
            )
        }

        val execution = try {
            registry.register(
                extensionId = request.extensionId,
                requestId = request.requestId,
                scriptName = validScript,
                timeoutMs = timeoutMs,
                onComplete = { result -> onComplete?.invoke(result) },
            )
        } catch (e: IllegalStateException) {
            return TermuxDispatchResult.Failure(
                reason = TermuxFailureReason.LIMIT_EXCEEDED,
                message = e.message ?: "Pending execution limit reached",
                cause = e,
            )
        }

        val cancelPendingIntent = try {
            launcher.launch(scriptPath, validArgs, request, execution)
        } catch (e: Throwable) {
            registry.expire(execution.token)
            return TermuxDispatchResult.Failure(
                reason = TermuxFailureReason.DISPATCH_ERROR,
                message = e.message ?: "Failed to start Termux RunCommandService",
                cause = e,
            )
        }

        cancelHooks[execution.token] = cancelPendingIntent
        val timeoutJob = scope.launch {
            delay(timeoutMs)
            val expired = registry.expire(execution.token) ?: return@launch
            cleanupExecution(execution.token, cancelIntent = true)
            val timeoutResult = TermuxCommandResult(
                exitCode = -1,
                stdout = "",
                stderr = "",
                errCode = TermuxConstants.ERR_TIMEOUT,
                errmsg = "Termux script '${expired.scriptName}' timed out after ${timeoutMs}ms",
                timedOut = true,
            )
            expired.onComplete(timeoutResult)
            _results.tryEmit(
                TermuxExecutionEvent(
                    extensionId = expired.extensionId,
                    requestId = expired.requestId,
                    scriptName = expired.scriptName,
                    result = timeoutResult,
                )
            )
        }
        timeoutJobs[execution.token] = timeoutJob

        return TermuxDispatchResult.Dispatched(
            requestId = request.requestId,
            scriptPath = scriptPath,
        )
    }

    override suspend fun executeScript(
        request: TermuxScriptRequest,
        allowedScripts: Set<String>,
        allowBackground: Boolean,
    ): Pair<TermuxDispatchResult, TermuxCommandResult?> {
        val deferred = CompletableDeferred<TermuxCommandResult>()
        val dispatchResult = enqueueScript(
            request = request,
            allowedScripts = allowedScripts,
            allowBackground = allowBackground,
            onComplete = { result -> deferred.complete(result) },
        )
        return if (dispatchResult is TermuxDispatchResult.Dispatched) {
            dispatchResult to deferred.await()
        } else {
            dispatchResult to null
        }
    }

    override fun onResultReceived(token: String?, result: TermuxCommandResult): Boolean {
        val execution = registry.consume(token) ?: return false
        cleanupExecution(execution.token, cancelIntent = false)
        execution.onComplete(result)
        _results.tryEmit(
            TermuxExecutionEvent(
                extensionId = execution.extensionId,
                requestId = execution.requestId,
                scriptName = execution.scriptName,
                result = result,
            )
        )
        return true
    }

    private fun cleanupExecution(token: String, cancelIntent: Boolean) {
        timeoutJobs.remove(token)?.cancel()
        val cancelHook = cancelHooks.remove(token)
        if (cancelIntent) {
            cancelHook?.invoke()
        }
    }
}
