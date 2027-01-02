package de.mm20.launcher2.extensions.integrity

import de.mm20.launcher2.extensions.ExtensionConstants
import java.io.File
import java.security.MessageDigest

sealed class IntegrityResult {
    data class Valid(
        val sha256: String,
        val files: Map<String, ByteArray>,
    ) : IntegrityResult()

    data class Invalid(
        val expectedSha256: String,
        val actualSha256: String?,
        val reason: String,
    ) : IntegrityResult()
}

object ExtensionIntegrity {
    private val HEX_CHARS = "0123456789abcdef".toCharArray()
    private val SVG_FILENAME_REGEX = Regex("^[a-zA-Z0-9._-]+\\.svg$")
    private val SHA256_REGEX = Regex("^[0-9a-f]{64}$")
    private val HASH_HEADER = "kluzo-kpack-v1\n".toByteArray(Charsets.UTF_8)

    fun isAllowedRelativePath(path: String): Boolean {
        if (path == ExtensionConstants.MANIFEST_ENTRY || path == ExtensionConstants.MAIN_JS_ENTRY) {
            return true
        }
        if (!path.startsWith(ExtensionConstants.ASSETS_DIR_PREFIX)) return false
        val fileName = path.removePrefix(ExtensionConstants.ASSETS_DIR_PREFIX)
        if (fileName.isEmpty() || fileName.contains('/') || fileName.contains('\\')) return false
        if (fileName.startsWith('.') || fileName.contains("..")) return false
        return SVG_FILENAME_REGEX.matches(fileName)
    }

    fun computeSha256(files: Map<String, ByteArray>): String {
        require(files.isNotEmpty()) { "Cannot compute SHA-256 of an empty file map" }
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(HASH_HEADER)

        for (path in files.keys.sorted()) {
            require(isValidNormalizedPath(path)) { "Invalid relative path in integrity hash: '$path'" }
            val bytes = files.getValue(path)
            digest.update(path.toByteArray(Charsets.UTF_8))
            digest.update(0.toByte())
            digest.update(bytes.size.toString().toByteArray(Charsets.US_ASCII))
            digest.update(0.toByte())
            digest.update(bytes)
            digest.update('\n'.code.toByte())
        }
        return toHex(digest.digest())
    }

    fun computeFileSha256(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256")
        return toHex(digest.digest(bytes))
    }

    fun formatShortSha256(sha256: String): String {
        val normalized = sha256.lowercase()
        return if (normalized.length > 24) {
            "${normalized.take(12)}…${normalized.takeLast(12)}"
        } else {
            normalized
        }
    }

    fun matchesConstantTime(expected: String, actual: String): Boolean {
        val exp = expected.lowercase()
        val act = actual.lowercase()
        if (!SHA256_REGEX.matches(exp) || !SHA256_REGEX.matches(act)) return false
        return MessageDigest.isEqual(
            exp.toByteArray(Charsets.US_ASCII),
            act.toByteArray(Charsets.US_ASCII),
        )
    }

    fun verifyPackageDirectory(pkgDir: File, expectedSha256: String): IntegrityResult {
        if (!pkgDir.exists() || !pkgDir.isDirectory) {
            return IntegrityResult.Invalid(
                expectedSha256 = expectedSha256,
                actualSha256 = null,
                reason = "Extension package directory is missing",
            )
        }
        val canonicalRoot = try {
            pkgDir.canonicalFile.toPath()
        } catch (e: Exception) {
            return IntegrityResult.Invalid(
                expectedSha256 = expectedSha256,
                actualSha256 = null,
                reason = "Unable to resolve canonical package directory: ${e.message}",
            )
        }

        val collected = LinkedHashMap<String, ByteArray>()
        var totalBytes = 0L

        try {
            pkgDir.walkTopDown().forEach { entry ->
                if (entry == pkgDir) return@forEach
                val canonicalEntry = entry.canonicalFile.toPath()
                if (!canonicalEntry.startsWith(canonicalRoot)) {
                    return IntegrityResult.Invalid(
                        expectedSha256 = expectedSha256,
                        actualSha256 = null,
                        reason = "Symlink or path escape detected inside package directory",
                    )
                }
                val relativePath = canonicalRoot.relativize(canonicalEntry).toString().replace(File.separatorChar, '/')
                if (entry.isDirectory) {
                    if (relativePath != "assets") {
                        return IntegrityResult.Invalid(
                            expectedSha256 = expectedSha256,
                            actualSha256 = null,
                            reason = "Unexpected directory '$relativePath' inside package directory",
                        )
                    }
                    return@forEach
                }
                if (!entry.isFile) {
                    return IntegrityResult.Invalid(
                        expectedSha256 = expectedSha256,
                        actualSha256 = null,
                        reason = "Unsupported file type for '$relativePath'",
                    )
                }
                if (!isAllowedRelativePath(relativePath)) {
                    return IntegrityResult.Invalid(
                        expectedSha256 = expectedSha256,
                        actualSha256 = null,
                        reason = "Unexpected file '$relativePath' inside package directory",
                    )
                }
                totalBytes += entry.length()
                if (totalBytes > ExtensionConstants.MAX_KPACK_UNCOMPRESSED_BYTES) {
                    return IntegrityResult.Invalid(
                        expectedSha256 = expectedSha256,
                        actualSha256 = null,
                        reason = "Package directory exceeds maximum allowed size",
                    )
                }
                collected[relativePath] = entry.readBytes()
            }
        } catch (e: Exception) {
            return IntegrityResult.Invalid(
                expectedSha256 = expectedSha256,
                actualSha256 = null,
                reason = "Failed reading package files: ${e.message}",
            )
        }

        if (!collected.containsKey(ExtensionConstants.MANIFEST_ENTRY) ||
            !collected.containsKey(ExtensionConstants.MAIN_JS_ENTRY)
        ) {
            return IntegrityResult.Invalid(
                expectedSha256 = expectedSha256,
                actualSha256 = null,
                reason = "Required files (manifest.json / main.js) are missing",
            )
        }

        val actualSha256 = computeSha256(collected)
        return if (matchesConstantTime(expectedSha256, actualSha256)) {
            IntegrityResult.Valid(sha256 = actualSha256, files = collected)
        } else {
            IntegrityResult.Invalid(
                expectedSha256 = expectedSha256,
                actualSha256 = actualSha256,
                reason = "SHA-256 mismatch (expected ${formatShortSha256(expectedSha256)}, found ${formatShortSha256(actualSha256)})",
            )
        }
    }

    private fun isValidNormalizedPath(path: String): Boolean {
        if (path.isEmpty() || path.startsWith('/') || path.contains('\\') || path.indexOf('\u0000') >= 0) {
            return false
        }
        return path.split('/').all { segment -> segment.isNotEmpty() && segment != "." && segment != ".." }
    }

    private fun toHex(bytes: ByteArray): String {
        val out = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            out[i * 2] = HEX_CHARS[v ushr 4]
            out[i * 2 + 1] = HEX_CHARS[v and 0x0F]
        }
        return String(out)
    }
}
