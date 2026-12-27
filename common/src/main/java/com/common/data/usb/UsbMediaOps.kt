package com.common.data.usb

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** File operations for USB media (MediaStore can't touch files it never indexed). */
object UsbMediaOps {

    /** USB media matching the same filters MediaStore queries use: optional bucket + AND-ed name terms. */
    fun query(bucketId: Int?, searchQuery: String?): List<UsbMediaFile> {
        if (!UsbMediaIndex.isStarted) return emptyList()
        val terms = searchQuery?.trim()?.takeIf { it.isNotEmpty() }?.split("\\s+".toRegex()).orEmpty()
        return UsbMediaIndex.allFiles().filter { f ->
            (bucketId == null || bucketId == 0 || f.bucketId == bucketId) &&
                terms.all { f.displayName.contains(it, ignoreCase = true) }
        }
    }

    /** Splits ids into (MediaStore ids, USB ids). */
    fun partition(ids: List<Long>): Pair<List<Long>, List<Long>> = ids.partition { !UsbMediaScanner.isUsbId(it) }

    fun isAllUsb(ids: Collection<Long>): Boolean = ids.isNotEmpty() && ids.all(UsbMediaScanner::isUsbId)

    /** USB has no system trash, so these are deleted permanently. Returns the number deleted. */
    suspend fun delete(ids: List<Long>): Int = withContext(Dispatchers.IO) {
        val context = UsbMediaIndex.appContext ?: return@withContext 0
        if (ids.isEmpty()) return@withContext 0
        val deleted = ids.mapNotNull(UsbMediaIndex::fileById).count { UsbDocs.delete(context, it.path) }
        if (deleted > 0) UsbMediaIndex.rescan()
        deleted
    }

    suspend fun rename(id: Long, newName: String): Boolean = withContext(Dispatchers.IO) {
        val context = UsbMediaIndex.appContext ?: return@withContext false
        val file = UsbMediaIndex.fileById(id) ?: return@withContext false
        val clean = newName.trim()
        clean.isNotBlank() && UsbDocs.rename(context, file.path, clean).also { if (it) UsbMediaIndex.rescan() }
    }

    /** Folder path for a USB bucket, or null when [bucketId] isn't a connected USB folder. */
    fun folderPath(bucketId: Int): String? = UsbMediaIndex.folderPath(bucketId)

    fun renameFolder(folderPath: String, newName: String): Boolean {
        val context = UsbMediaIndex.appContext ?: return false
        val clean = newName.trim()
        return clean.isNotBlank() && UsbDocs.rename(context, folderPath, clean).also { if (it) UsbMediaIndex.rescan() }
    }
}
