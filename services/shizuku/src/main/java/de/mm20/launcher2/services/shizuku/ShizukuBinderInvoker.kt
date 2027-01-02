package de.mm20.launcher2.services.shizuku

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Process
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuBinderWrapper
import rikka.shizuku.SystemServiceHelper
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

internal object ShizukuBinderInvoker {

    fun invokeStartActivity(
        service: Any,
        callingPackage: String?,
        intent: Intent,
    ): Int {
        val methods = service.javaClass.methods.filter { it.name == "startActivity" }
        // API 30+: (IApplicationThread, String, String, Intent, String, IBinder, String, int, int, ProfilerInfo, Bundle)
        val api30Method = methods.firstOrNull { method ->
            val p = method.parameterTypes
            p.size == 11 &&
                p[1] == String::class.java &&
                p[2] == String::class.java &&
                p[3] == Intent::class.java &&
                p[4] == String::class.java &&
                p[6] == String::class.java &&
                p[7] == Int::class.javaPrimitiveType &&
                p[8] == Int::class.javaPrimitiveType &&
                p[10] == Bundle::class.java
        }
        if (api30Method != null) {
            val result = api30Method.invoke(
                service,
                null,
                callingPackage,
                null,
                intent,
                null,
                null,
                null,
                0,
                0,
                null,
                null,
            )
            return result as Int
        }

        // API 26–29: (IApplicationThread, String, Intent, String, IBinder, String, int, int, ProfilerInfo, Bundle)
        val api26Method = methods.firstOrNull { method ->
            val p = method.parameterTypes
            p.size == 10 &&
                p[1] == String::class.java &&
                p[2] == Intent::class.java &&
                p[3] == String::class.java &&
                p[5] == String::class.java &&
                p[6] == Int::class.javaPrimitiveType &&
                p[7] == Int::class.javaPrimitiveType &&
                p[9] == Bundle::class.java
        }
        if (api26Method != null) {
            val result = api26Method.invoke(
                service,
                null,
                callingPackage,
                intent,
                null,
                null,
                null,
                0,
                0,
                null,
                null,
            )
            return result as Int
        }

        throw NoSuchMethodException("No compatible startActivity method found on ${service.javaClass.name}")
    }

    @Suppress("UNCHECKED_CAST")
    fun invokeSetPackagesSuspended(
        service: Any,
        packageName: String,
        suspended: Boolean,
        callingPackage: String,
        userId: Int,
    ): Array<String>? {
        val packages = arrayOf(packageName)
        val methods = service.javaClass.methods.filter { it.name == "setPackagesSuspendedAsUser" }

        // API 34 QPR / 35–37 (9 params):
        // (String[], boolean, PersistableBundle, PersistableBundle, SuspendDialogInfo, int flags, String suspendingPackage, int suspendingUserId, int targetUserId)
        val api35Method = methods.firstOrNull { method ->
            val p = method.parameterTypes
            p.size == 9 &&
                p[0] == Array<String>::class.java &&
                p[1] == Boolean::class.javaPrimitiveType &&
                p[5] == Int::class.javaPrimitiveType &&
                p[6] == String::class.java &&
                p[7] == Int::class.javaPrimitiveType &&
                p[8] == Int::class.javaPrimitiveType
        }
        if (api35Method != null) {
            return api35Method.invoke(
                service,
                packages,
                suspended,
                null,
                null,
                null,
                0,
                callingPackage,
                userId,
                userId,
            ) as Array<String>?
        }

        // API 34 (8 params):
        // (String[], boolean, PersistableBundle, PersistableBundle, SuspendDialogInfo, int flags, String callingPackage, int userId)
        val api34Method = methods.firstOrNull { method ->
            val p = method.parameterTypes
            p.size == 8 &&
                p[0] == Array<String>::class.java &&
                p[1] == Boolean::class.javaPrimitiveType &&
                p[5] == Int::class.javaPrimitiveType &&
                p[6] == String::class.java &&
                p[7] == Int::class.javaPrimitiveType
        }
        if (api34Method != null) {
            return api34Method.invoke(
                service,
                packages,
                suspended,
                null,
                null,
                null,
                0,
                callingPackage,
                userId,
            ) as Array<String>?
        }

        // API 28 (7 params with String dialogMessage) & API 29–33 (7 params with SuspendDialogInfo):
        // (String[], boolean, PersistableBundle, PersistableBundle, dialogMessage|dialogInfo, String callingPackage, int userId)
        val api28To33Method = methods.firstOrNull { method ->
            val p = method.parameterTypes
            p.size == 7 &&
                p[0] == Array<String>::class.java &&
                p[1] == Boolean::class.javaPrimitiveType &&
                p[5] == String::class.java &&
                p[6] == Int::class.javaPrimitiveType
        }
        if (api28To33Method != null) {
            return api28To33Method.invoke(
                service,
                packages,
                suspended,
                null,
                null,
                null,
                callingPackage,
                userId,
            ) as Array<String>?
        }

        // API 26–27 (3 params): (String[], boolean, int userId)
        val api26Method = methods.firstOrNull { method ->
            val p = method.parameterTypes
            p.size == 3 &&
                p[0] == Array<String>::class.java &&
                p[1] == Boolean::class.javaPrimitiveType &&
                p[2] == Int::class.javaPrimitiveType
        }
        if (api26Method != null) {
            return api26Method.invoke(
                service,
                packages,
                suspended,
                userId,
            ) as Array<String>?
        }

        throw NoSuchMethodException(
            "No compatible setPackagesSuspendedAsUser method found on ${service.javaClass.name}"
        )
    }

    fun invokeForceStopPackage(
        service: Any,
        packageName: String,
        userId: Int,
    ) {
        val method: Method = service.javaClass.getMethod(
            "forceStopPackage",
            String::class.java,
            Int::class.javaPrimitiveType,
        )
        method.invoke(service, packageName, userId)
    }

    fun unwrapTargetException(error: Throwable): Throwable {
        return if (error is InvocationTargetException && error.targetException != null) {
            error.targetException
        } else {
            error
        }
    }
}

internal interface ShizukuBackend {
    fun pingBinder(): Boolean
    fun isPreV11(): Boolean
    fun checkSelfPermission(): Int
    fun shouldShowRequestPermissionRationale(): Boolean
    fun requestPermission(requestCode: Int)
    fun getServerUid(): Int
    fun currentUserId(): Int
    fun addBinderReceivedListenerSticky(listener: () -> Unit)
    fun addBinderDeadListener(listener: () -> Unit)
    fun addRequestPermissionResultListener(listener: (Int, Int) -> Unit)
    fun startHiddenActivity(packageName: String, className: String, extras: Bundle?): ShizukuOperationResult
    fun setPackageSuspended(packageName: String, suspended: Boolean): ShizukuOperationResult
    fun forceStopPackage(packageName: String): ShizukuOperationResult
}

internal class RikkaShizukuBackend : ShizukuBackend {

    override fun pingBinder(): Boolean = try {
        Shizuku.pingBinder()
    } catch (_: Throwable) {
        false
    }

    override fun isPreV11(): Boolean = try {
        Shizuku.isPreV11()
    } catch (_: Throwable) {
        false
    }

    override fun checkSelfPermission(): Int = try {
        Shizuku.checkSelfPermission()
    } catch (_: Throwable) {
        PackageManager.PERMISSION_DENIED
    }

    override fun shouldShowRequestPermissionRationale(): Boolean = try {
        Shizuku.shouldShowRequestPermissionRationale()
    } catch (_: Throwable) {
        false
    }

    override fun requestPermission(requestCode: Int) {
        Shizuku.requestPermission(requestCode)
    }

    override fun getServerUid(): Int = try {
        Shizuku.getUid()
    } catch (_: Throwable) {
        -1
    }

    override fun currentUserId(): Int = Process.myUid() / 100_000

    override fun addBinderReceivedListenerSticky(listener: () -> Unit) {
        Shizuku.addBinderReceivedListenerSticky(listener)
    }

    override fun addBinderDeadListener(listener: () -> Unit) {
        Shizuku.addBinderDeadListener(listener)
    }

    override fun addRequestPermissionResultListener(listener: (Int, Int) -> Unit) {
        Shizuku.addRequestPermissionResultListener(listener)
    }

    override fun startHiddenActivity(
        packageName: String,
        className: String,
        extras: Bundle?,
    ): ShizukuOperationResult {
        return runBinderCall {
            val service = obtainActivityTaskService()
            val intent = Intent().apply {
                component = ComponentName(packageName, className)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (extras != null) {
                    putExtras(extras)
                }
            }
            val callingPackage = if (getServerUid() == 0) null else SHELL_PACKAGE
            val statusCode = ShizukuBinderInvoker.invokeStartActivity(service, callingPackage, intent)
            if (statusCode >= 0) {
                ShizukuOperationResult.Success(detail = "Activity started (code=$statusCode)")
            } else {
                ShizukuOperationResult.Failure(
                    reason = ShizukuFailureReason.REMOTE_ERROR,
                    message = "ActivityManager returned start error code $statusCode",
                )
            }
        }
    }

    override fun setPackageSuspended(
        packageName: String,
        suspended: Boolean,
    ): ShizukuOperationResult {
        return runBinderCall {
            val service = obtainSystemServiceStub(
                serviceName = "package",
                stubClassName = "android.content.pm.IPackageManager\$Stub",
            )
            val callingPackage = if (getServerUid() == 0) ROOT_CALLER else SHELL_PACKAGE
            val failedPackages = ShizukuBinderInvoker.invokeSetPackagesSuspended(
                service = service,
                packageName = packageName,
                suspended = suspended,
                callingPackage = callingPackage,
                userId = currentUserId(),
            )
            if (failedPackages.isNullOrEmpty()) {
                ShizukuOperationResult.Success(
                    detail = if (suspended) "Package suspended" else "Package unsuspended"
                )
            } else {
                ShizukuOperationResult.Failure(
                    reason = ShizukuFailureReason.PACKAGE_FAILED,
                    message = "Failed to change suspension for: ${failedPackages.joinToString()}",
                )
            }
        }
    }

    override fun forceStopPackage(packageName: String): ShizukuOperationResult {
        return runBinderCall {
            val service = obtainSystemServiceStub(
                serviceName = "activity",
                stubClassName = "android.app.IActivityManager\$Stub",
            )
            ShizukuBinderInvoker.invokeForceStopPackage(
                service = service,
                packageName = packageName,
                userId = currentUserId(),
            )
            ShizukuOperationResult.Success(detail = "Package force-stopped")
        }
    }

    @SuppressLint("PrivateApi")
    private fun obtainActivityTaskService(): Any {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val atmBinder = SystemServiceHelper.getSystemService("activity_task")
            if (atmBinder != null) {
                return wrapBinderAsInterface(atmBinder, "android.app.IActivityTaskManager\$Stub")
            }
        }
        return obtainSystemServiceStub(
            serviceName = "activity",
            stubClassName = "android.app.IActivityManager\$Stub",
        )
    }

    @SuppressLint("PrivateApi")
    private fun obtainSystemServiceStub(serviceName: String, stubClassName: String): Any {
        val rawBinder = SystemServiceHelper.getSystemService(serviceName)
            ?: throw IllegalStateException("System service '$serviceName' unavailable")
        return wrapBinderAsInterface(rawBinder, stubClassName)
    }

    @SuppressLint("PrivateApi")
    private fun wrapBinderAsInterface(rawBinder: IBinder, stubClassName: String): Any {
        val wrapped = ShizukuBinderWrapper(rawBinder)
        val stubClass = Class.forName(stubClassName)
        val asInterface = stubClass.getMethod("asInterface", IBinder::class.java)
        return asInterface.invoke(null, wrapped)
            ?: throw IllegalStateException("asInterface returned null for $stubClassName")
    }

    private inline fun runBinderCall(block: () -> ShizukuOperationResult): ShizukuOperationResult {
        return try {
            block()
        } catch (e: Throwable) {
            when (val cause = ShizukuBinderInvoker.unwrapTargetException(e)) {
                is SecurityException -> ShizukuOperationResult.Failure(
                    reason = ShizukuFailureReason.SECURITY_DENIED,
                    message = cause.message ?: "Denied by Android security policy",
                    cause = cause,
                )

                is ClassNotFoundException,
                is NoSuchMethodException,
                is IllegalAccessException -> ShizukuOperationResult.Failure(
                    reason = ShizukuFailureReason.HIDDEN_API_BLOCKED,
                    message = cause.message ?: "System Binder API blocked or unavailable on this Android version",
                    cause = cause,
                )

                else -> ShizukuOperationResult.Failure(
                    reason = ShizukuFailureReason.REMOTE_ERROR,
                    message = cause.message ?: cause.javaClass.simpleName,
                    cause = cause,
                )
            }
        }
    }

    companion object {
        private const val SHELL_PACKAGE = "com.android.shell"
        private const val ROOT_CALLER = "root"
    }
}
