package de.mm20.launcher2.services.extensions.sync

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.ByteArrayOutputStream
import java.io.File

interface KluzoFolderStorage {
    val folderUriString: String
    val displayName: String

    fun hasValidAccess(): Boolean
    fun listChildNames(subdirectory: String? = null): List<String>
    fun readBytes(fileName: String, subdirectory: String? = null): ByteArray?
    fun readToFile(fileName: String, destination: File, subdirectory: String? = null): Boolean
    fun writeBytes(fileName: String, mimeType: String, bytes: ByteArray, subdirectory: String? = null): Boolean
    fun writeFromFile(fileName: String, mimeType: String, source: File, subdirectory: String? = null): Boolean
    fun deleteChild(fileName: String, subdirectory: String? = null): Boolean
}

fun interface KluzoFolderStorageFactory {
    fun open(treeUri: Uri): KluzoFolderStorage
}

class SafKluzoFolderStorageFactory(
    private val context: Context,
) : KluzoFolderStorageFactory {
    override fun open(treeUri: Uri): KluzoFolderStorage = SafKluzoFolderStorage(context, treeUri)
}

class SafKluzoFolderStorage(
    private val context: Context,
    private val treeUri: Uri,
) : KluzoFolderStorage {

    override val folderUriString: String = treeUri.toString()

    override val displayName: String
        get() = try {
            val docId = DocumentsContract.getTreeDocumentId(treeUri)
            docId.substringAfter(':', docId).ifBlank { docId }
        } catch (_: Throwable) {
            treeUri.lastPathSegment ?: "Kluzo"
        }

    override fun hasValidAccess(): Boolean {
        return try {
            val hasPersisted = context.contentResolver.persistedUriPermissions.any {
                it.uri == treeUri && it.isReadPermission && it.isWritePermission
            }
            if (!hasPersisted) return false
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val rootDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId)
            context.contentResolver.query(
                rootDocUri,
                arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID),
                null,
                null,
                null,
            )?.use { it.moveToFirst() } == true
        } catch (_: Throwable) {
            false
        }
    }

    override fun listChildNames(subdirectory: String?): List<String> {
        val parentDocId = resolveParentDocId(subdirectory, createIfMissing = false) ?: return emptyList()
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val names = mutableListOf<String>()
        return try {
            context.contentResolver.query(
                childrenUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                val nameCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                while (cursor.moveToNext()) {
                    if (nameCol >= 0) {
                        val name = cursor.getString(nameCol)
                        if (!name.isNullOrBlank()) names.add(name)
                    }
                }
            }
            names
        } catch (_: Throwable) {
            emptyList()
        }
    }

    override fun readBytes(fileName: String, subdirectory: String?): ByteArray? {
        val docUri = findChildDocUri(fileName, subdirectory) ?: return null
        return try {
            context.contentResolver.openInputStream(docUri)?.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8 * 1024)
                var total = 0L
                while (true) {
                    val read = input.read(buf)
                    if (read < 0) break
                    total += read
                    if (total > MAX_READ_BYTES) return null
                    out.write(buf, 0, read)
                }
                out.toByteArray()
            }
        } catch (_: Throwable) {
            null
        }
    }

    override fun readToFile(fileName: String, destination: File, subdirectory: String?): Boolean {
        val docUri = findChildDocUri(fileName, subdirectory) ?: return false
        return try {
            destination.parentFile?.mkdirs()
            context.contentResolver.openInputStream(docUri)?.use { input ->
                destination.outputStream().use { output ->
                    input.copyTo(output)
                }
                true
            } ?: false
        } catch (_: Throwable) {
            destination.delete()
            false
        }
    }

    override fun writeBytes(
        fileName: String,
        mimeType: String,
        bytes: ByteArray,
        subdirectory: String?,
    ): Boolean {
        val docUri = findOrCreateChildDocUri(fileName, mimeType, subdirectory) ?: return false
        return try {
            openOutputTruncated(docUri)?.use { out ->
                out.write(bytes)
                out.flush()
                true
            } ?: false
        } catch (_: Throwable) {
            false
        }
    }

    override fun writeFromFile(
        fileName: String,
        mimeType: String,
        source: File,
        subdirectory: String?,
    ): Boolean {
        if (!source.isFile) return false
        val docUri = findOrCreateChildDocUri(fileName, mimeType, subdirectory) ?: return false
        return try {
            openOutputTruncated(docUri)?.use { out ->
                source.inputStream().use { input ->
                    input.copyTo(out)
                }
                out.flush()
                true
            } ?: false
        } catch (_: Throwable) {
            false
        }
    }

    override fun deleteChild(fileName: String, subdirectory: String?): Boolean {
        val docUri = findChildDocUri(fileName, subdirectory) ?: return false
        return try {
            DocumentsContract.deleteDocument(context.contentResolver, docUri)
        } catch (_: Throwable) {
            false
        }
    }

    private fun openOutputTruncated(docUri: Uri) =
        try {
            context.contentResolver.openOutputStream(docUri, "wt")
        } catch (_: Throwable) {
            context.contentResolver.openOutputStream(docUri, "w")
        }

    private fun findOrCreateChildDocUri(
        fileName: String,
        mimeType: String,
        subdirectory: String?,
    ): Uri? {
        val parentDocId = resolveParentDocId(subdirectory, createIfMissing = true) ?: return null
        findChild(parentDocId, fileName)?.let { return it.uri }
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)
        return try {
            DocumentsContract.createDocument(context.contentResolver, parentUri, mimeType, fileName)
        } catch (_: Throwable) {
            null
        }
    }

    private fun findChildDocUri(fileName: String, subdirectory: String?): Uri? {
        val parentDocId = resolveParentDocId(subdirectory, createIfMissing = false) ?: return null
        return findChild(parentDocId, fileName)?.uri
    }

    private fun resolveParentDocId(subdirectory: String?, createIfMissing: Boolean): String? {
        val rootDocId = try {
            DocumentsContract.getTreeDocumentId(treeUri)
        } catch (_: Throwable) {
            return null
        }
        if (subdirectory.isNullOrBlank()) return rootDocId

        val existing = findChild(rootDocId, subdirectory)
        if (existing != null) {
            return if (existing.mimeType == DocumentsContract.Document.MIME_TYPE_DIR) {
                existing.docId
            } else {
                null
            }
        }
        if (!createIfMissing) return null

        val rootDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId)
        val createdDirUri = try {
            DocumentsContract.createDocument(
                context.contentResolver,
                rootDocUri,
                DocumentsContract.Document.MIME_TYPE_DIR,
                subdirectory,
            )
        } catch (_: Throwable) {
            return null
        } ?: return null

        return try {
            DocumentsContract.getDocumentId(createdDirUri)
        } catch (_: Throwable) {
            null
        }
    }

    private data class ChildDoc(val docId: String, val uri: Uri, val mimeType: String?)

    private fun findChild(parentDocId: String, displayName: String): ChildDoc? {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        return try {
            context.contentResolver.query(
                childrenUri,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE,
                ),
                null,
                null,
                null,
            )?.use { cursor ->
                val idCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                while (cursor.moveToNext()) {
                    if (nameCol >= 0 && idCol >= 0 && cursor.getString(nameCol) == displayName) {
                        val docId = cursor.getString(idCol)
                        val mime = if (mimeCol >= 0) cursor.getString(mimeCol) else null
                        return@use ChildDoc(
                            docId = docId,
                            uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId),
                            mimeType = mime,
                        )
                    }
                }
                null
            }
        } catch (_: Throwable) {
            null
        }
    }

    companion object {
        private const val MAX_READ_BYTES = 24L * 1024L * 1024L
    }
}

class LocalDirectoryKluzoFolderStorage(
    private val rootDir: File,
    override val displayName: String = rootDir.name,
) : KluzoFolderStorage {

    override val folderUriString: String = rootDir.toURI().toString()

    override fun hasValidAccess(): Boolean {
        return rootDir.exists() && rootDir.isDirectory && rootDir.canRead() && rootDir.canWrite()
    }

    override fun listChildNames(subdirectory: String?): List<String> {
        val dir = resolveDir(subdirectory, createIfMissing = false) ?: return emptyList()
        return dir.list().orEmpty().toList()
    }

    override fun readBytes(fileName: String, subdirectory: String?): ByteArray? {
        val file = resolveFile(fileName, subdirectory, createParent = false) ?: return null
        if (!file.isFile) return null
        return try {
            file.readBytes()
        } catch (_: Throwable) {
            null
        }
    }

    override fun readToFile(fileName: String, destination: File, subdirectory: String?): Boolean {
        val file = resolveFile(fileName, subdirectory, createParent = false) ?: return false
        if (!file.isFile) return false
        return try {
            destination.parentFile?.mkdirs()
            file.copyTo(destination, overwrite = true)
            true
        } catch (_: Throwable) {
            false
        }
    }

    override fun writeBytes(
        fileName: String,
        mimeType: String,
        bytes: ByteArray,
        subdirectory: String?,
    ): Boolean {
        val file = resolveFile(fileName, subdirectory, createParent = true) ?: return false
        return try {
            file.writeBytes(bytes)
            true
        } catch (_: Throwable) {
            false
        }
    }

    override fun writeFromFile(
        fileName: String,
        mimeType: String,
        source: File,
        subdirectory: String?,
    ): Boolean {
        if (!source.isFile) return false
        val file = resolveFile(fileName, subdirectory, createParent = true) ?: return false
        return try {
            source.copyTo(file, overwrite = true)
            true
        } catch (_: Throwable) {
            false
        }
    }

    override fun deleteChild(fileName: String, subdirectory: String?): Boolean {
        val file = resolveFile(fileName, subdirectory, createParent = false) ?: return false
        return file.exists() && file.delete()
    }

    private fun resolveDir(subdirectory: String?, createIfMissing: Boolean): File? {
        val dir = if (subdirectory.isNullOrBlank()) rootDir else File(rootDir, subdirectory)
        if (!dir.exists()) {
            if (!createIfMissing) return null
            if (!dir.mkdirs()) return null
        }
        val canonicalRoot = rootDir.canonicalFile.toPath()
        val canonicalDir = dir.canonicalFile.toPath()
        return if (canonicalDir.startsWith(canonicalRoot) && dir.isDirectory) dir else null
    }

    private fun resolveFile(fileName: String, subdirectory: String?, createParent: Boolean): File? {
        if (fileName.isBlank() || fileName.contains('/') || fileName.contains('\\') || fileName == "..") {
            return null
        }
        val dir = resolveDir(subdirectory, createIfMissing = createParent) ?: return null
        val target = File(dir, fileName)
        val canonicalDir = dir.canonicalFile.toPath()
        val canonicalTarget = target.canonicalFile.toPath()
        return if (canonicalTarget.startsWith(canonicalDir) && canonicalTarget != canonicalDir) target else null
    }
}
