package de.mm20.launcher2.extensions.security

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

interface SignatureChecker {
    fun resolveProviderPackage(authority: String): String?
    fun hasSignatureMatch(targetPackage: String): Boolean
}

class AndroidSignatureChecker(
    private val context: Context,
) : SignatureChecker {

    override fun resolveProviderPackage(authority: String): String? {
        if (authority.isBlank()) return null
        return try {
            val providerInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.resolveContentProvider(
                    authority,
                    PackageManager.ComponentInfoFlags.of(0),
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.resolveContentProvider(authority, 0)
            }
            providerInfo?.packageName?.takeIf { it.isNotBlank() }
        } catch (_: Throwable) {
            null
        }
    }

    override fun hasSignatureMatch(targetPackage: String): Boolean {
        if (targetPackage.isBlank()) return false
        return try {
            context.packageManager.checkSignatures(
                context.packageName,
                targetPackage,
            ) == PackageManager.SIGNATURE_MATCH
        } catch (_: Throwable) {
            false
        }
    }
}
