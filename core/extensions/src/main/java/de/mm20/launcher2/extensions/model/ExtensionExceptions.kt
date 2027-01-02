package de.mm20.launcher2.extensions.model

open class KpackException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

class ZipSlipException(message: String) : KpackException(message)

class SizeLimitExceededException(message: String) : KpackException(message)

class DisallowedEntryException(message: String) : KpackException(message)

class MissingRequiredEntryException(message: String) : KpackException(message)

class UnsafeSvgException(message: String, cause: Throwable? = null) : KpackException(message, cause)

class MalformedArchiveException(message: String, cause: Throwable? = null) : KpackException(message, cause)

class InvalidManifestException(message: String, cause: Throwable? = null) : KpackException(message, cause)

class UnsupportedSchemaVersionException(
    val found: Int,
    val supported: Int,
) : KpackException("Unsupported manifest schemaVersion=$found (supported: $supported)")

class UnsupportedEngineApiException(
    val required: Int,
    val supported: Int,
) : KpackException("Extension requires engineApiVersion=$required, but this Kluzo build supports up to $supported")

class ExtensionIntegrityException(
    val extensionId: String,
    val expectedSha256: String,
    val actualSha256: String?,
    message: String = "Integrity check failed for '$extensionId' (expected $expectedSha256, got ${actualSha256 ?: "invalid"})",
) : KpackException(message)
