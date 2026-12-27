package com.common.data.usb

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.util.Log
import java.io.File

/**
 * Path-based access to USB volumes, hiding whether a volume is reached through the file system
 * ([UsbVolume.Access.FILE]) or a granted SAF tree ([UsbVolume.Access.SAF]). Paths are always
 * `/storage/<uuid>/...` so identities (bucket ids, hidden paths) are the same in both modes.
 */
object UsbDocs {

    private const val TAG = "UsbDocs"

    data class Child(
        val name: String,
        val documentId: String,
        val mimeType: String,
        val size: Long,
        val lastModified: Long
    ) {
        val isDirectory: Boolean get() = mimeType == Document.MIME_TYPE_DIR
    }

    fun documentId(volume: UsbVolume, path: String): String =
        volume.uuid + ":" + path.removePrefix(volume.rootPath).trim('/')

    fun pathFor(volume: UsbVolume, documentId: String): String {
        val rel = documentId.substringAfter(':', "").trim('/')
        return if (rel.isEmpty()) volume.rootPath else "${volume.rootPath}/$rel"
    }

    fun documentUri(volume: UsbVolume, path: String): Uri? =
        volume.treeUri?.let { DocumentsContract.buildDocumentUriUsingTree(it, documentId(volume, path)) }

    /** Children of the SAF document [parentDocumentId]; empty on any failure (e.g. drive pulled). */
    fun listChildren(context: Context, volume: UsbVolume, parentDocumentId: String): List<Child> {
        val tree = volume.treeUri ?: return emptyList()
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentDocumentId)
        val projection = arrayOf(
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
            Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED
        )
        return try {
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { c ->
                val out = ArrayList<Child>(c.count)
                while (c.moveToNext()) {
                    out.add(Child(
                        documentId = c.getString(0) ?: continue,
                        name = c.getString(1) ?: continue,
                        mimeType = c.getString(2) ?: "",
                        size = if (c.isNull(3)) 0L else c.getLong(3),
                        lastModified = if (c.isNull(4)) 0L else c.getLong(4)
                    ))
                }
                out
            } ?: emptyList()
        } catch (e: Exception) {
            Log.w(TAG, "listChildren failed for $parentDocumentId", e)
            emptyList()
        }
    }

    /** Names of the entries directly inside [folderPath] on a USB volume; empty if missing. */
    fun childNames(context: Context, folderPath: String, directoriesOnly: Boolean = false): Set<String> {
        val volume = UsbVolumeMonitor.volumeForPath(folderPath) ?: return emptySet()
        return when (volume.access) {
            UsbVolume.Access.FILE -> runCatching {
                File(folderPath).listFiles()?.filter { !directoriesOnly || it.isDirectory }?.map { it.name }?.toSet()
            }.getOrNull().orEmpty()
            UsbVolume.Access.SAF -> listChildren(context, volume, documentId(volume, folderPath))
                .filter { !directoriesOnly || it.isDirectory }.mapTo(HashSet()) { it.name }
            UsbVolume.Access.NEEDS_GRANT -> emptySet()
        }
    }

    fun exists(context: Context, path: String): Boolean {
        val parent = path.substringBeforeLast('/')
        return path.substringAfterLast('/') in childNames(context, parent)
    }

    /** Creates every missing folder of [folderPath]; returns true when it exists afterwards. */
    fun ensureDirectory(context: Context, folderPath: String): Boolean {
        val volume = UsbVolumeMonitor.volumeForPath(folderPath) ?: return false
        return when (volume.access) {
            UsbVolume.Access.FILE -> runCatching { File(folderPath).let { it.isDirectory || it.mkdirs() } }.getOrDefault(false)
            UsbVolume.Access.SAF -> try {
                val segments = folderPath.removePrefix(volume.rootPath).trim('/').split('/').filter { it.isNotEmpty() }
                var currentPath = volume.rootPath
                for (segment in segments) {
                    val next = "$currentPath/$segment"
                    if (segment !in childNames(context, currentPath, directoriesOnly = true)) {
                        val parentUri = documentUri(volume, currentPath) ?: return false
                        DocumentsContract.createDocument(context.contentResolver, parentUri, Document.MIME_TYPE_DIR, segment)
                            ?: return false
                    }
                    currentPath = next
                }
                true
            } catch (e: Exception) {
                Log.e(TAG, "ensureDirectory failed for $folderPath", e)
                false
            }
            UsbVolume.Access.NEEDS_GRANT -> false
        }
    }

    /** Creates an empty file and returns a URI to write it through, or null on failure. */
    fun createFile(context: Context, folderPath: String, mimeType: String, name: String): Uri? {
        val volume = UsbVolumeMonitor.volumeForPath(folderPath) ?: return null
        return try {
            when (volume.access) {
                UsbVolume.Access.FILE -> File(folderPath, name).let { f ->
                    if (f.exists() || f.createNewFile()) UsbFileProvider.uriFor(context, f) else null
                }
                UsbVolume.Access.SAF -> documentUri(volume, folderPath)?.let { parent ->
                    DocumentsContract.createDocument(context.contentResolver, parent, mimeType, name)
                }
                UsbVolume.Access.NEEDS_GRANT -> null
            }
        } catch (e: Exception) {
            Log.e(TAG, "createFile failed for $folderPath/$name", e)
            null
        }
    }

    /**
     * Writes [name] into [folderPath] via a hidden temp file that is renamed only after [write]
     * succeeds, so a pulled drive never leaves a half-written file under the real name.
     * An existing [name] is replaced. Returns false (temp removed when possible) on any failure.
     */
    fun writeFile(
        context: Context,
        folderPath: String,
        name: String,
        mimeType: String,
        write: (java.io.OutputStream) -> Unit
    ): Boolean {
        val volume = UsbVolumeMonitor.volumeForPath(folderPath) ?: return false
        val tempName = ".$name.part"
        return when (volume.access) {
            UsbVolume.Access.FILE -> {
                val temp = File(folderPath, tempName)
                var written = false
                try {
                    java.io.FileOutputStream(temp).use { out -> write(out); out.fd.sync() }
                    written = true
                    val target = File(folderPath, name)
                    (!target.exists() || target.delete()) && temp.renameTo(target)
                } catch (e: Exception) {
                    Log.e(TAG, "writeFile failed for $folderPath/$name", e)
                    false
                }.also { ok -> if (!ok && !written) runCatching { temp.delete() } }
            }
            UsbVolume.Access.SAF -> {
                val parent = documentUri(volume, folderPath) ?: return false
                var tempUri: Uri? = null
                var written = false
                try {
                    tempUri = DocumentsContract.createDocument(context.contentResolver, parent, mimeType, tempName)
                        ?: return false
                    val out = context.contentResolver.openOutputStream(tempUri, "w") ?: return false
                    out.use(write)
                    written = true
                    if (name in childNames(context, folderPath)) delete(context, "$folderPath/$name")
                    DocumentsContract.renameDocument(context.contentResolver, tempUri, name) != null
                } catch (e: Exception) {
                    Log.e(TAG, "writeFile failed for $folderPath/$name", e)
                    false
                }.also { ok ->
                    // A fully written temp is kept if only the final rename failed, so the data isn't lost.
                    if (!ok && !written) tempUri?.let { runCatching { DocumentsContract.deleteDocument(context.contentResolver, it) } }
                }
            }
            UsbVolume.Access.NEEDS_GRANT -> false
        }
    }

    /** URI for an existing entry at [path] (file-provider or SAF), for reading / writing / deleting. */
    fun uriForPath(context: Context, path: String): Uri? {
        val volume = UsbVolumeMonitor.volumeForPath(path) ?: return null
        return when (volume.access) {
            UsbVolume.Access.FILE -> UsbFileProvider.uriFor(context, File(path))
            UsbVolume.Access.SAF -> documentUri(volume, path)
            UsbVolume.Access.NEEDS_GRANT -> null
        }
    }

    fun delete(context: Context, path: String): Boolean {
        val volume = UsbVolumeMonitor.volumeForPath(path) ?: return false
        return try {
            when (volume.access) {
                UsbVolume.Access.FILE -> File(path).delete()
                UsbVolume.Access.SAF -> documentUri(volume, path)?.let {
                    DocumentsContract.deleteDocument(context.contentResolver, it)
                } ?: false
                UsbVolume.Access.NEEDS_GRANT -> false
            }
        } catch (e: Exception) {
            Log.e(TAG, "delete failed for $path", e)
            false
        }
    }

    /** Renames the entry at [path] in place; returns false if [newName] is taken or the rename fails. */
    fun rename(context: Context, path: String, newName: String): Boolean {
        val volume = UsbVolumeMonitor.volumeForPath(path) ?: return false
        val parent = path.substringBeforeLast('/')
        if (childNames(context, parent).any { it.equals(newName, ignoreCase = true) }) return false
        return try {
            when (volume.access) {
                UsbVolume.Access.FILE -> File(path).renameTo(File(parent, newName))
                UsbVolume.Access.SAF -> documentUri(volume, path)?.let {
                    DocumentsContract.renameDocument(context.contentResolver, it, newName) != null
                } ?: false
                UsbVolume.Access.NEEDS_GRANT -> false
            }
        } catch (e: Exception) {
            Log.e(TAG, "rename failed for $path", e)
            false
        }
    }
}
