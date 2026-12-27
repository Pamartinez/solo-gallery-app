package com.common.data.util

import android.content.ContentResolver
import android.content.ContentValues
import android.net.Uri
import android.os.Environment
import android.util.Log
import com.common.data.model.ConflictResolution
import com.common.data.usb.UsbDocs
import com.common.data.usb.UsbMediaIndex
import com.common.data.usb.UsbNotices
import com.common.data.usb.UsbVolumeMonitor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Shared copy / move logic for media files in MediaStore.
 *
 * Both image-library and video-library have identical transfer loops that differ
 * only in which [Uri] collection they target (`MediaStore.Images.Media.*` vs
 * `MediaStore.Video.Media.*`).  This helper encapsulates the shared loop so it
 * is maintained in one place.
 *
 * Usage in a repository:
 * ```kotlin
 * suspend fun moveImages(images: List<ImageItem>, destFolderPath: String, …) =
 *     MediaTransferHelper.transfer(
 *         items            = images,
 *         mediaCollectionUri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
 *         contentResolver  = contentResolver,
 *         getSourceUri     = { it.contentUri },
 *         getDisplayName   = { it.displayName },
 *         getMimeType      = { it.mimeType },
 *         getFilePath      = { getFilePath(it) },
 *         destFolderPath   = destFolderPath,
 *         deleteSource     = true,
 *         …
 *     )
 * ```
 */
object MediaTransferHelper {

    /**
     * Transfers [items] to [destFolderPath] inside [mediaCollectionUri].
     *
     * @param items              list of media items to transfer
     * @param mediaCollectionUri e.g. `MediaStore.Images.Media.EXTERNAL_CONTENT_URI`
     * @param contentResolver    caller's [ContentResolver]
     * @param getSourceUri       extracts the content [Uri] from an item
     * @param getDisplayName     extracts the display file name from an item
     * @param getMimeType        extracts the MIME type string from an item
     * @param getFilePath        returns the legacy file path for an item's URI (used as
     *                           delete fallback); may return `null`
     * @param context            needed for [MediaFileUtils.scanFile] on delete fallback
     * @param destFolderPath     absolute destination folder path
     * @param deleteSource       `true` = move, `false` = copy
     * @param onProgress         called with (completedIndex, total) after each item
     * @param isCancelled        polling cancellation flag; loop breaks when `true`
     * @param onConflict         suspending callback invoked when a same-name file exists
     *                           at the destination; returns the chosen [ConflictResolution]
     * @param logTag             tag for FileLogger messages
     *
     * Either side may be on a USB drive. If a drive is pulled mid-operation the loop stops, the
     * partial file is removed, and a "USB removed — X of Y" notice is posted.
     */
    suspend fun <T> transfer(
        items: List<T>,
        mediaCollectionUri: Uri,
        contentResolver: ContentResolver,
        getSourceUri: (T) -> Uri,
        getDisplayName: (T) -> String,
        getMimeType: (T) -> String,
        getFilePath: (Uri) -> String?,
        context: android.content.Context,
        destFolderPath: String,
        deleteSource: Boolean,
        onProgress: (current: Int, total: Int) -> Unit = { _, _ -> },
        isCancelled: () -> Boolean = { false },
        onConflict: suspend (fileName: String) -> ConflictResolution = { ConflictResolution.RENAME },
        logTag: String = "MediaTransferHelper"
    ): Boolean = withContext(Dispatchers.IO) {
        if (items.isEmpty()) return@withContext false
        val operationName = if (deleteSource) "Move" else "Copy"
        val destVolume = UsbVolumeMonitor.volumeForPath(destFolderPath)
        var touchedUsb = destVolume != null
        var transferred = 0
        var volumeRemoved = false

        try {
            @Suppress("DEPRECATION")
            val externalRoot = Environment.getExternalStorageDirectory().absolutePath
            val relativePath = destFolderPath.removePrefix(externalRoot).trimStart('/')

            // Destination was on a drive that has since been unplugged (e.g. picked before removal).
            if (destVolume == null && destFolderPath.startsWith("/storage/") && !destFolderPath.startsWith(externalRoot)) {
                volumeRemoved = true
                return@withContext false
            }

            for ((index, item) in items.withIndex()) {
                if (isCancelled()) break
                onProgress(index, items.size)

                val sourceUri    = getSourceUri(item)
                val displayName  = getDisplayName(item)
                val mimeType     = getMimeType(item)
                val usbSource    = UsbMediaIndex.fileByUri(sourceUri)
                val sourceVolume = usbSource?.let { f -> UsbVolumeMonitor.volumes.value.firstOrNull { it.uuid == f.volumeUuid } }
                if (usbSource != null) touchedUsb = true

                val involved = listOfNotNull(destVolume, sourceVolume)
                fun volumeGone() = (usbSource != null && sourceVolume == null) ||
                    involved.any { !UsbVolumeMonitor.isStillMounted(context, it) }
                if (involved.isNotEmpty() && volumeGone()) { volumeRemoved = true; break }

                try {
                    val result = if (destVolume != null) {
                        transferToUsb(
                            context, contentResolver, sourceUri, usbSource?.path ?: getFilePath(sourceUri),
                            usbSource != null, displayName, mimeType, destFolderPath, deleteSource, onConflict, logTag
                        )
                    } else {
                        transferToMediaStore(
                            context, contentResolver, mediaCollectionUri, relativePath, sourceUri, usbSource?.path,
                            displayName, mimeType, getFilePath, deleteSource, onConflict, logTag
                        )
                    }
                    when (result) {
                        ItemResult.DONE    -> transferred++
                        ItemResult.SKIPPED -> onProgress(index + 1, items.size)
                        ItemResult.FAILED  -> if (involved.isNotEmpty() && volumeGone()) { volumeRemoved = true; break }
                    }
                } catch (itemEx: Exception) {
                    Log.e(logTag, "Failed to ${operationName.lowercase()} $displayName", itemEx)
                    if (involved.isNotEmpty() && volumeGone()) { volumeRemoved = true; break }
                }
            }

            onProgress(items.size, items.size)
            transferred > 0
        } catch (opEx: Exception) {
            Log.e(logTag, "$operationName operation failed", opEx)
            false
        } finally {
            if (touchedUsb) UsbMediaIndex.rescan()
            if (volumeRemoved) {
                val verb = if (deleteSource) "moved" else "copied"
                UsbNotices.post("USB removed — $transferred of ${items.size} items $verb")
            }
        }
    }

    private enum class ItemResult { DONE, SKIPPED, FAILED }

    private suspend fun transferToMediaStore(
        context: android.content.Context,
        contentResolver: ContentResolver,
        mediaCollectionUri: Uri,
        relativePath: String,
        sourceUri: Uri,
        usbSourcePath: String?,
        displayName: String,
        mimeType: String,
        getFilePath: (Uri) -> String?,
        deleteSource: Boolean,
        onConflict: suspend (fileName: String) -> ConflictResolution,
        logTag: String
    ): ItemResult {
        var finalName = displayName
        val existingUri = MediaFileUtils.findExistingFile(
            contentResolver, mediaCollectionUri, relativePath, displayName
        )

        // Always show the conflict dialog when a file with the same name
        // already exists at the destination — even if it is the source file
        // itself (e.g. moving / copying to the same folder).
        if (existingUri != null) {
            when (onConflict(displayName)) {
                ConflictResolution.SKIP,
                ConflictResolution.SKIP_ALL    -> return ItemResult.SKIPPED

                ConflictResolution.REPLACE,
                ConflictResolution.REPLACE_ALL -> {
                    // Same file — replacing it with itself is a no-op.
                    if (existingUri == sourceUri) return ItemResult.SKIPPED
                    // Different file — remove it so we can write the new one.
                    try { contentResolver.delete(existingUri, null, null) } catch (_: Exception) {}
                }

                ConflictResolution.RENAME      -> {
                    finalName = MediaFileUtils.generateUniqueName(
                        contentResolver, mediaCollectionUri, relativePath, displayName
                    )
                }
            }
        }

        // ── Insert pending entry ──────────────────────────────
        val destValues = ContentValues().apply {
            put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, finalName)
            put(android.provider.MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val destUri = contentResolver.insert(mediaCollectionUri, destValues) ?: return ItemResult.FAILED

        // ── Stream copy ───────────────────────────────────────
        val copySuccess = try {
            val inputStream  = contentResolver.openInputStream(sourceUri)
            val outputStream = inputStream?.let { contentResolver.openOutputStream(destUri) }
            if (inputStream == null || outputStream == null) {
                inputStream?.close()
                false
            } else {
                inputStream.use { inp -> outputStream.use { out -> inp.copyTo(out, bufferSize = 8192) } }
                true
            }
        } catch (copyEx: Exception) {
            Log.e(logTag, "Stream copy failed for $displayName", copyEx)
            false
        }

        if (!copySuccess) {
            try { contentResolver.delete(destUri, null, null) } catch (_: Exception) {}
            return ItemResult.FAILED
        }

        // Mark complete
        val updateValues = ContentValues().apply {
            put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0)
        }
        contentResolver.update(destUri, updateValues, null, null)

        // The source is only deleted once its copy has fully succeeded.
        if (deleteSource) deleteSourceFile(context, contentResolver, sourceUri, usbSourcePath, getFilePath)
        return ItemResult.DONE
    }

    private suspend fun transferToUsb(
        context: android.content.Context,
        contentResolver: ContentResolver,
        sourceUri: Uri,
        sourcePath: String?,
        sourceIsUsb: Boolean,
        displayName: String,
        mimeType: String,
        destFolderPath: String,
        deleteSource: Boolean,
        onConflict: suspend (fileName: String) -> ConflictResolution,
        logTag: String
    ): ItemResult {
        if (!UsbDocs.ensureDirectory(context, destFolderPath)) return ItemResult.FAILED

        // USB drives are usually exFAT/FAT32, which compare names case-insensitively.
        val existingNames = UsbDocs.childNames(context, destFolderPath).mapTo(HashSet()) { it.lowercase() }
        var finalName = displayName
        if (displayName.lowercase() in existingNames) {
            when (onConflict(displayName)) {
                ConflictResolution.SKIP,
                ConflictResolution.SKIP_ALL    -> return ItemResult.SKIPPED

                ConflictResolution.REPLACE,
                ConflictResolution.REPLACE_ALL -> {
                    if (sourcePath != null && sourcePath.equals("$destFolderPath/$displayName", ignoreCase = true)) return ItemResult.SKIPPED
                }

                ConflictResolution.RENAME      -> finalName = uniqueFileName(existingNames, displayName)
            }
        }

        val written = try {
            val input = contentResolver.openInputStream(sourceUri) ?: return ItemResult.FAILED
            input.use { inp ->
                UsbDocs.writeFile(context, destFolderPath, finalName, mimeType) { out -> inp.copyTo(out, bufferSize = 64 * 1024) }
            }
        } catch (copyEx: Exception) {
            Log.e(logTag, "USB copy failed for $displayName", copyEx)
            false
        }
        if (!written) return ItemResult.FAILED

        // The source is only deleted once its copy has fully succeeded.
        if (deleteSource) deleteSourceFile(context, contentResolver, sourceUri, sourcePath.takeIf { sourceIsUsb }) { sourcePath }
        return ItemResult.DONE
    }

    private fun deleteSourceFile(
        context: android.content.Context,
        contentResolver: ContentResolver,
        sourceUri: Uri,
        usbSourcePath: String?,
        getFilePath: (Uri) -> String?
    ) {
        if (usbSourcePath != null) {
            UsbDocs.delete(context, usbSourcePath)
            return
        }
        val deleted = try {
            contentResolver.delete(sourceUri, null, null) > 0
        } catch (_: Exception) {
            false
        }
        if (deleted) return
        val sourcePath = getFilePath(sourceUri) ?: return
        val sourceFile = File(sourcePath)
        if (sourceFile.delete()) MediaFileUtils.scanFile(context, sourceFile)
    }

    /** [existingLower] holds the folder's names lower-cased. */
    private fun uniqueFileName(existingLower: Set<String>, displayName: String): String {
        val dotIndex = displayName.lastIndexOf('.')
        val stem = if (dotIndex >= 0) displayName.substring(0, dotIndex) else displayName
        val ext  = if (dotIndex >= 0) displayName.substring(dotIndex) else ""
        for (counter in 1..9999) {
            val candidate = "$stem($counter)$ext"
            if (candidate.lowercase() !in existingLower) return candidate
        }
        return "$stem(${System.currentTimeMillis()})$ext"
    }
}
