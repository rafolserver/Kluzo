package de.mm20.launcher2.extensions.kpack

import de.mm20.launcher2.extensions.ExtensionConstants
import de.mm20.launcher2.extensions.integrity.ExtensionIntegrity
import de.mm20.launcher2.extensions.manifest.ManifestValidator
import de.mm20.launcher2.extensions.model.DisallowedEntryException
import de.mm20.launcher2.extensions.model.MalformedArchiveException
import de.mm20.launcher2.extensions.model.MissingRequiredEntryException
import de.mm20.launcher2.extensions.model.ParsedKpack
import de.mm20.launcher2.extensions.model.SizeLimitExceededException
import de.mm20.launcher2.extensions.model.ZipSlipException
import java.io.ByteArrayOutputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipInputStream

class KpackParser {

    fun parse(inputStream: InputStream): ParsedKpack {
        val rawFiles = LinkedHashMap<String, ByteArray>()
        val seenPaths = HashSet<String>()
        var entryCount = 0
        var totalUncompressedBytes = 0L

        val boundedStream = BoundedInputStream(
            inputStream,
            ExtensionConstants.MAX_KPACK_COMPRESSED_BYTES,
        )

        try {
            ZipInputStream(boundedStream).use { zip ->
                while (true) {
                    val entry: ZipEntry = zip.nextEntry ?: break
                    entryCount++
                    if (entryCount > ExtensionConstants.MAX_KPACK_ENTRY_COUNT) {
                        throw SizeLimitExceededException(
                            "Archive contains too many entries (max ${ExtensionConstants.MAX_KPACK_ENTRY_COUNT})"
                        )
                    }

                    val normalized = validateEntryNameAgainstZipSlip(entry.name, entry.isDirectory)

                    if (entry.isDirectory) {
                        if (normalized != ExtensionConstants.ASSETS_DIR_PREFIX) {
                            throw DisallowedEntryException("Directory '$normalized' is not allowed inside .kpack")
                        }
                        zip.closeEntry()
                        continue
                    }

                    if (!seenPaths.add(normalized)) {
                        throw MalformedArchiveException("Duplicate entry '$normalized' inside .kpack")
                    }

                    if (!ExtensionIntegrity.isAllowedRelativePath(normalized)) {
                        throw DisallowedEntryException("Entry '$normalized' is not allowed inside .kpack")
                    }

                    val entryCap = entrySizeLimit(normalized)
                    val bytes = readEntryBounded(
                        zip = zip,
                        path = normalized,
                        entryLimitBytes = entryCap,
                        remainingArchiveBytes = ExtensionConstants.MAX_KPACK_UNCOMPRESSED_BYTES - totalUncompressedBytes,
                    )
                    totalUncompressedBytes += bytes.size.toLong()
                    rawFiles[normalized] = bytes
                    zip.closeEntry()
                }
            }
        } catch (e: SizeLimitExceededException) {
            throw e
        } catch (e: ZipSlipException) {
            throw e
        } catch (e: DisallowedEntryException) {
            throw e
        } catch (e: MalformedArchiveException) {
            throw e
        } catch (e: ZipException) {
            throw MalformedArchiveException("Invalid ZIP structure in .kpack: ${e.message}", e)
        }

        if (rawFiles.isEmpty()) {
            throw MalformedArchiveException("The .kpack file is empty or not a valid ZIP archive")
        }

        val manifestBytes = rawFiles[ExtensionConstants.MANIFEST_ENTRY]
            ?: throw MissingRequiredEntryException("Missing required file 'manifest.json'")
        val mainJsBytes = rawFiles[ExtensionConstants.MAIN_JS_ENTRY]
            ?: throw MissingRequiredEntryException("Missing required file 'main.js'")

        val manifestJson = decodeStrictUtf8(manifestBytes, ExtensionConstants.MANIFEST_ENTRY)
        val mainJs = decodeStrictUtf8(mainJsBytes, ExtensionConstants.MAIN_JS_ENTRY)
        if (mainJs.isBlank()) {
            throw MalformedArchiveException("'main.js' must not be empty")
        }

        val manifest = ManifestValidator.parseAndValidate(manifestJson)

        val finalFiles = sortedMapOf<String, ByteArray>()
        finalFiles[ExtensionConstants.MANIFEST_ENTRY] = manifestBytes
        finalFiles[ExtensionConstants.MAIN_JS_ENTRY] = mainJsBytes

        var finalTotalBytes = manifestBytes.size.toLong() + mainJsBytes.size.toLong()
        for ((path, bytes) in rawFiles) {
            if (path.startsWith(ExtensionConstants.ASSETS_DIR_PREFIX)) {
                val sanitizedSvg = SvgSanitizer.sanitize(bytes, path)
                finalFiles[path] = sanitizedSvg
                finalTotalBytes += sanitizedSvg.size.toLong()
            }
        }

        val sha256 = ExtensionIntegrity.computeSha256(finalFiles)
        return ParsedKpack(
            manifest = manifest,
            mainJs = mainJs,
            files = LinkedHashMap(finalFiles),
            sha256 = sha256,
            totalUncompressedBytes = finalTotalBytes,
        )
    }

    private fun validateEntryNameAgainstZipSlip(rawName: String, isDirectory: Boolean): String {
        if (rawName.isBlank()) {
            throw ZipSlipException("Empty entry name inside .kpack")
        }
        if (rawName.indexOf('\u0000') >= 0) {
            throw ZipSlipException("Entry name contains NUL byte")
        }
        if (rawName.contains('\\')) {
            throw ZipSlipException("Backslash path separator forbidden in entry '$rawName'")
        }
        if (rawName.startsWith('/') || rawName.contains(':')) {
            throw ZipSlipException("Absolute or drive-prefixed path forbidden in entry '$rawName'")
        }

        val trimmedForSegments = if (isDirectory) rawName.trimEnd('/') else rawName
        if (trimmedForSegments.isEmpty()) {
            throw ZipSlipException("Invalid directory entry '$rawName'")
        }
        val segments = trimmedForSegments.split('/')
        for (segment in segments) {
            if (segment.isEmpty() || segment == "." || segment == "..") {
                throw ZipSlipException("Path traversal or invalid segment in entry '$rawName'")
            }
        }
        return if (isDirectory) "$trimmedForSegments/" else trimmedForSegments
    }

    private fun entrySizeLimit(path: String): Long = when {
        path == ExtensionConstants.MANIFEST_ENTRY -> ExtensionConstants.MAX_MANIFEST_BYTES.toLong()
        path == ExtensionConstants.MAIN_JS_ENTRY -> ExtensionConstants.MAX_MAIN_JS_BYTES.toLong()
        else -> ExtensionConstants.MAX_SVG_ASSET_BYTES.toLong()
    }

    private fun readEntryBounded(
        zip: ZipInputStream,
        path: String,
        entryLimitBytes: Long,
        remainingArchiveBytes: Long,
    ): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var entryTotal = 0L

        while (true) {
            val read = zip.read(buffer)
            if (read == -1) break
            entryTotal += read.toLong()
            if (entryTotal > entryLimitBytes) {
                throw SizeLimitExceededException(
                    "Entry '$path' exceeds maximum size of $entryLimitBytes bytes"
                )
            }
            if (entryTotal > remainingArchiveBytes) {
                throw SizeLimitExceededException(
                    "Uncompressed .kpack content exceeds maximum total size of ${ExtensionConstants.MAX_KPACK_UNCOMPRESSED_BYTES} bytes"
                )
            }
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }

    private fun decodeStrictUtf8(bytes: ByteArray, entryPath: String): String {
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (e: CharacterCodingException) {
            throw MalformedArchiveException("Entry '$entryPath' is not valid UTF-8", e)
        }
    }

    private class BoundedInputStream(
        source: InputStream,
        private val maxBytes: Long,
    ) : FilterInputStream(source) {
        private var bytesRead = 0L

        override fun read(): Int {
            val value = super.read()
            if (value != -1) {
                bytesRead++
                if (bytesRead > maxBytes) {
                    throw SizeLimitExceededException(
                        "Compressed .kpack exceeds maximum allowed size of $maxBytes bytes"
                    )
                }
            }
            return value
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val count = super.read(b, off, len)
            if (count > 0) {
                bytesRead += count.toLong()
                if (bytesRead > maxBytes) {
                    throw SizeLimitExceededException(
                        "Compressed .kpack exceeds maximum allowed size of $maxBytes bytes"
                    )
                }
            }
            return count
        }
    }
}
