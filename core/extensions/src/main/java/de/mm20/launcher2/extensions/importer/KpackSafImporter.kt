package de.mm20.launcher2.extensions.importer

import android.content.ContentResolver
import android.net.Uri
import de.mm20.launcher2.extensions.kpack.KpackParser
import de.mm20.launcher2.extensions.model.ExtensionAuditSession
import de.mm20.launcher2.extensions.model.MalformedArchiveException
import de.mm20.launcher2.extensions.storage.ExtensionRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class KpackSafImporter(
    private val contentResolver: ContentResolver,
    private val parser: KpackParser,
    private val registry: ExtensionRegistry,
) {
    suspend fun inspectFromUri(uri: Uri): ExtensionAuditSession = withContext(Dispatchers.IO) {
        val inputStream = contentResolver.openInputStream(uri)
            ?: throw MalformedArchiveException("Unable to open selected .kpack file")
        val parsed = inputStream.use { stream ->
            parser.parse(stream)
        }
        registry.buildAuditSession(parsed)
    }
}
