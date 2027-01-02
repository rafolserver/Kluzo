package de.mm20.launcher2.services.shizuku

import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ShizukuValidatorAndClientTest {

    private class FakeShizukuBackend(
        var binderAlive: Boolean = true,
        var preV11: Boolean = false,
        var permission: Int = PackageManager.PERMISSION_GRANTED,
        var rationale: Boolean = false,
    ) : ShizukuBackend {
        val calls = mutableListOf<String>()

        override fun pingBinder(): Boolean = binderAlive
        override fun isPreV11(): Boolean = preV11
        override fun checkSelfPermission(): Int = permission
        override fun shouldShowRequestPermissionRationale(): Boolean = rationale
        override fun requestPermission(requestCode: Int) {
            calls.add("requestPermission:$requestCode")
        }
        override fun getServerUid(): Int = 2000
        override fun currentUserId(): Int = 0
        override fun addBinderReceivedListenerSticky(listener: () -> Unit) {}
        override fun addBinderDeadListener(listener: () -> Unit) {}
        override fun addRequestPermissionResultListener(listener: (Int, Int) -> Unit) {}

        override fun startHiddenActivity(
            packageName: String,
            className: String,
            extras: Bundle?,
        ): ShizukuOperationResult {
            calls.add("start:$packageName/$className")
            return ShizukuOperationResult.Success("started")
        }

        override fun setPackageSuspended(
            packageName: String,
            suspended: Boolean,
        ): ShizukuOperationResult {
            calls.add("suspend:$packageName:$suspended")
            return ShizukuOperationResult.Success("updated")
        }

        override fun forceStopPackage(packageName: String): ShizukuOperationResult {
            calls.add("forceStop:$packageName")
            return ShizukuOperationResult.Success("stopped")
        }
    }

    @Test
    fun validatesStrictPackageNamesAndRejectsInjectionAttempts() {
        assertEquals("com.whatsapp", ShizukuValidator.validatePackageName("com.whatsapp"))
        assertEquals(
            "com.rafol.kluzo_app.v2",
            ShizukuValidator.validatePackageName("com.rafol.kluzo_app.v2"),
        )

        val invalid = listOf(
            "",
            "android",
            "1com.foo",
            "com.1foo",
            "com.foo;id",
            "com.foo|cat",
            "com.foo&&ls",
            "com.foo$(id)",
            "com.foo/bar",
            "com.foo..bar",
            "com.foo bar",
            "a." + "b".repeat(255),
        )
        for (pkg in invalid) {
            var threw = false
            try {
                ShizukuValidator.validatePackageName(pkg)
            } catch (_: IllegalArgumentException) {
                threw = true
            }
            assertTrue("Expected IllegalArgumentException for '$pkg'", threw)
        }
    }

    @Test
    fun normalizesComponentsAndRejectsWildcardsOrMalformedValues() {
        assertEquals(
            "com.foo/com.foo.HiddenActivity",
            ShizukuValidator.normalizeComponent("com.foo", ".HiddenActivity"),
        )
        assertEquals(
            "com.foo" to "com.foo.HiddenActivity",
            ShizukuValidator.parseAndNormalizeComponent("com.foo/.HiddenActivity"),
        )
        assertEquals(
            "com.foo" to "com.foo.HiddenActivity",
            ShizukuValidator.requireAllowedComponent(
                packageName = "com.foo",
                className = "com.foo.HiddenActivity",
                allowedComponents = setOf("com.foo/.HiddenActivity"),
            ),
        )

        val invalid = listOf("", "com.foo", "com.foo/", "/.Bar", "com.foo/*", "com.foo/a/b", "com.foo/..Bar")
        for (comp in invalid) {
            var threw = false
            try {
                ShizukuValidator.parseAndNormalizeComponent(comp)
            } catch (_: IllegalArgumentException) {
                threw = true
            }
            assertTrue("Expected IllegalArgumentException for '$comp'", threw)
        }
    }

    @Test
    fun enforcesFailClosedAllowlistsBeforeTouchingBackend() = runTest {
        val backend = FakeShizukuBackend()
        val client = ShizukuClientImpl(backend, StandardTestDispatcher(testScheduler))

        var threwComponent = false
        try {
            client.startHiddenActivity(
                flattenedComponent = "com.evil/.SecretActivity",
                allowedComponents = setOf("com.good/.MainActivity"),
            )
        } catch (_: SecurityException) {
            threwComponent = true
        }
        assertTrue(threwComponent)

        var threwPackage = false
        try {
            client.setPackageSuspended(
                packageName = "com.evil.app",
                suspended = true,
                allowedPackages = setOf("com.allowed.app"),
            )
        } catch (_: SecurityException) {
            threwPackage = true
        }
        assertTrue(threwPackage)

        var threwAction = false
        try {
            client.forceStopPackage(
                packageName = "com.allowed.app",
                allowedPackages = setOf("com.allowed.app"),
                allowedActions = setOf(ShizukuPackageAction.SUSPEND),
            )
        } catch (_: SecurityException) {
            threwAction = true
        }
        assertTrue(threwAction)
        assertTrue(backend.calls.isEmpty())
    }

    @Test
    fun gatesOperationsOnShizukuStatus() = runTest {
        val backend = FakeShizukuBackend(binderAlive = false)
        val client = ShizukuClientImpl(backend, StandardTestDispatcher(testScheduler))

        val notRunning = client.forceStopPackage("com.allowed.app", setOf("com.allowed.app"))
        assertEquals(
            ShizukuFailureReason.NOT_RUNNING,
            (notRunning as ShizukuOperationResult.Failure).reason,
        )

        backend.binderAlive = true
        backend.preV11 = true
        val preV11 = client.forceStopPackage("com.allowed.app", setOf("com.allowed.app"))
        assertEquals(
            ShizukuFailureReason.UNSUPPORTED_PRE_V11,
            (preV11 as ShizukuOperationResult.Failure).reason,
        )

        backend.preV11 = false
        backend.permission = PackageManager.PERMISSION_DENIED
        val permNeeded = client.forceStopPackage("com.allowed.app", setOf("com.allowed.app"))
        assertEquals(
            ShizukuFailureReason.PERMISSION_REQUIRED,
            (permNeeded as ShizukuOperationResult.Failure).reason,
        )
        assertTrue(backend.calls.isEmpty())

        backend.permission = PackageManager.PERMISSION_GRANTED
        val ready = client.forceStopPackage("com.allowed.app", setOf("com.allowed.app"))
        assertTrue(ready is ShizukuOperationResult.Success)
        assertEquals(listOf("forceStop:com.allowed.app"), backend.calls)
    }

    // Fake Binder stubs matching AOSP method signatures across Android API 26–37
    class FakeAtmApi30 {
        var lastCallingPackage: String? = null
        fun startActivity(
            caller: Any?,
            callingPackage: String?,
            callingFeatureId: String?,
            intent: Intent?,
            resolvedType: String?,
            resultTo: android.os.IBinder?,
            resultWho: String?,
            requestCode: Int,
            flags: Int,
            profilerInfo: Any?,
            options: Bundle?,
        ): Int {
            lastCallingPackage = callingPackage
            return 0
        }
    }

    class FakeAtmApi26 {
        var lastCallingPackage: String? = null
        fun startActivity(
            caller: Any?,
            callingPackage: String?,
            intent: Intent?,
            resolvedType: String?,
            resultTo: android.os.IBinder?,
            resultWho: String?,
            requestCode: Int,
            flags: Int,
            profilerInfo: Any?,
            options: Bundle?,
        ): Int {
            lastCallingPackage = callingPackage
            return 2
        }
    }

    class FakePmApi35 {
        var lastArgs: String? = null
        fun setPackagesSuspendedAsUser(
            packageNames: Array<String>,
            suspended: Boolean,
            appExtras: Any?,
            launcherExtras: Any?,
            dialogInfo: Any?,
            flags: Int,
            suspendingPackage: String,
            suspendingUserId: Int,
            targetUserId: Int,
        ): Array<String>? {
            lastArgs = "${packageNames.joinToString()}:$suspended:$suspendingPackage:$suspendingUserId:$targetUserId"
            return emptyArray()
        }
    }

    class FakePmApi34 {
        var lastArgs: String? = null
        fun setPackagesSuspendedAsUser(
            packageNames: Array<String>,
            suspended: Boolean,
            appExtras: Any?,
            launcherExtras: Any?,
            dialogInfo: Any?,
            flags: Int,
            callingPackage: String,
            userId: Int,
        ): Array<String>? {
            lastArgs = "${packageNames.joinToString()}:$suspended:$callingPackage:$userId"
            return emptyArray()
        }
    }

    class FakePmApi29 {
        var lastArgs: String? = null
        fun setPackagesSuspendedAsUser(
            packageNames: Array<String>,
            suspended: Boolean,
            appExtras: Any?,
            launcherExtras: Any?,
            dialogInfo: Any?,
            callingPackage: String,
            userId: Int,
        ): Array<String>? {
            lastArgs = "${packageNames.joinToString()}:$suspended:$callingPackage:$userId"
            return arrayOf("com.fail.pkg")
        }
    }

    class FakePmApi28 {
        var lastArgs: String? = null
        fun setPackagesSuspendedAsUser(
            packageNames: Array<String>,
            suspended: Boolean,
            appExtras: Any?,
            launcherExtras: Any?,
            dialogMessage: String?,
            callingPackage: String,
            userId: Int,
        ): Array<String>? {
            lastArgs = "${packageNames.joinToString()}:$suspended:$callingPackage:$userId"
            return null
        }
    }

    class FakePmApi26 {
        var lastArgs: String? = null
        fun setPackagesSuspendedAsUser(
            packageNames: Array<String>,
            suspended: Boolean,
            userId: Int,
        ): Array<String>? {
            lastArgs = "${packageNames.joinToString()}:$suspended:$userId"
            return emptyArray()
        }
    }

    class FakeAmForceStop {
        var lastArgs: String? = null
        fun forceStopPackage(packageName: String, userId: Int) {
            lastArgs = "$packageName:$userId"
        }
    }

    @Test
    fun binderInvokerHandlesAllAospApiSignatures() {
        val atm30 = FakeAtmApi30()
        assertEquals(0, ShizukuBinderInvoker.invokeStartActivity(atm30, "com.android.shell", Intent()))
        assertEquals("com.android.shell", atm30.lastCallingPackage)

        val atm26 = FakeAtmApi26()
        assertEquals(2, ShizukuBinderInvoker.invokeStartActivity(atm26, "com.android.shell", Intent()))
        assertEquals("com.android.shell", atm26.lastCallingPackage)

        val pm35 = FakePmApi35()
        assertEquals(0, ShizukuBinderInvoker.invokeSetPackagesSuspended(pm35, "com.demo.app", true, "com.android.shell", 0)!!.size)
        assertEquals("com.demo.app:true:com.android.shell:0:0", pm35.lastArgs)

        val pm34 = FakePmApi34()
        assertEquals(0, ShizukuBinderInvoker.invokeSetPackagesSuspended(pm34, "com.demo.app", false, "com.android.shell", 10)!!.size)
        assertEquals("com.demo.app:false:com.android.shell:10", pm34.lastArgs)

        val pm29 = FakePmApi29()
        assertEquals(listOf("com.fail.pkg"), ShizukuBinderInvoker.invokeSetPackagesSuspended(pm29, "com.fail.pkg", true, "com.android.shell", 0)!!.toList())
        assertEquals("com.fail.pkg:true:com.android.shell:0", pm29.lastArgs)

        val pm28 = FakePmApi28()
        assertFalse(ShizukuBinderInvoker.invokeSetPackagesSuspended(pm28, "com.demo.app", true, "root", 0)?.isNotEmpty() == true)
        assertEquals("com.demo.app:true:root:0", pm28.lastArgs)

        val pm26 = FakePmApi26()
        assertEquals(0, ShizukuBinderInvoker.invokeSetPackagesSuspended(pm26, "com.demo.app", false, "com.android.shell", 0)!!.size)
        assertEquals("com.demo.app:false:0", pm26.lastArgs)

        val am = FakeAmForceStop()
        ShizukuBinderInvoker.invokeForceStopPackage(am, "com.demo.app", 0)
        assertEquals("com.demo.app:0", am.lastArgs)
    }
}
