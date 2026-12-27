package com.common.data.usb

import android.content.Context
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.Log
import android.webkit.MimeTypeMap
import com.common.util.Crc64
import kotlinx.coroutines.ensureActive
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext

enum class UsbMediaKind { IMAGE, VIDEO }

/** A media file found on a USB drive by [UsbMediaScanner] (not indexed by MediaStore). */
data class UsbMediaFile(
    val id: Long,
    val path: String,
    val displayName: String,
    val folderPath: String,
    val bucketId: Int,
    val bucketName: String,
    val size: Long,
    /** Seconds, like MediaStore.DATE_MODIFIED. */
    val dateModified: Long,
    val mimeType: String,
    val volumeUuid: String,
    val uri: Uri,
    val width: Int = 0,
    val height: Int = 0,
    val orientation: Int = 0,
    val durationMs: Long = 0L,
    /** File's own last-modified in ms; with path + size it tells whether saved metadata is still valid. */
    val sourceModifiedMs: Long = 0L
)

object UsbMediaScanner {

    private const val TAG = "UsbMediaScanner"
    private const val MAX_DEPTH = 24

    private val SKIPPED_DIRS = setOf("android", "lost.dir", "system volume information", "\$recycle.bin")

    private val IMAGE_EXT = setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "bmp", "dng")
    private val VIDEO_EXT = setOf("mp4", "m4v", "3gp", "3g2", "mkv", "webm", "mov", "avi", "ts", "wmv", "flv", "mpg", "mpeg")

    private data class Meta(val width: Int, val height: Int, val orientation: Int, val durationMs: Long)

    /** One file seen during the walk, before metadata is read. */
    private data class Entry(val path: String, val folderPath: String, val name: String, val size: Long, val lastModifiedMs: Long, val uri: Uri?)

    // Survives rescans so only new/changed files pay for metadata extraction.
    private val metaCache = ConcurrentHashMap<String, Meta>()

    /** Same formula MediaStore uses for BUCKET_ID, so USB folders get stable ids across replugs. */
    fun bucketIdFor(folderPath: String): Int = folderPath.lowercase(Locale.ROOT).hashCode()

    /** Negative so it can never collide with a MediaStore _ID. */
    fun idFor(path: String): Long = -(Crc64.hash(path) and 0x3FFF_FFFF_FFFF_FFFFL) - 1L

    fun isUsbId(id: Long): Boolean = id < 0L

    /** Primes the metadata cache from a saved index so unchanged files aren't re-read. */
    fun seed(files: List<UsbMediaFile>) {
        files.forEach { f ->
            metaCache.putIfAbsent("${f.path}|${f.size}|${f.sourceModifiedMs}", Meta(f.width, f.height, f.orientation, f.durationMs))
        }
    }

    suspend fun scan(context: Context, volume: UsbVolume, kind: UsbMediaKind): List<UsbMediaFile> {
        val extensions = if (kind == UsbMediaKind.IMAGE) IMAGE_EXT else VIDEO_EXT
        val entries = when (volume.access) {
            UsbVolume.Access.FILE -> walkFiles(context, volume, extensions)
            UsbVolume.Access.SAF -> walkDocuments(context, volume, extensions)
            UsbVolume.Access.NEEDS_GRANT -> emptyList()
        }
        val alreadyIndexed = mediaStorePaths(context, volume, kind)
        val result = ArrayList<UsbMediaFile>(entries.size)
        for (e in entries) {
            coroutineContext.ensureActive()
            if (e.path in alreadyIndexed) continue
            buildFile(context, e, volume, kind)?.let(result::add)
        }
        return result
    }

    private suspend fun walkFiles(context: Context, volume: UsbVolume, extensions: Set<String>): List<Entry> {
        val out = ArrayList<Entry>()
        val stack = ArrayDeque<Pair<File, Int>>().apply { add(File(volume.rootPath) to 0) }
        while (stack.isNotEmpty()) {
            coroutineContext.ensureActive()
            val (dir, depth) = stack.removeLast()
            val children = try { dir.listFiles() } catch (_: Exception) { null } ?: continue
            if (children.any { it.name == ".nomedia" }) continue
            for (child in children) {
                val name = child.name
                if (name.startsWith(".")) continue
                val isDir = try { child.isDirectory } catch (_: Exception) { false }
                if (isDir) {
                    if (depth < MAX_DEPTH && name.lowercase(Locale.ROOT) !in SKIPPED_DIRS) stack.add(child to depth + 1)
                } else if (extensionOf(name) in extensions) {
                    val uri = UsbFileProvider.uriFor(context, child) ?: continue
                    out.add(Entry(child.absolutePath, dir.absolutePath, name, child.length(), child.lastModified(), uri))
                }
            }
        }
        return out
    }

    private suspend fun walkDocuments(context: Context, volume: UsbVolume, extensions: Set<String>): List<Entry> {
        val tree = volume.treeUri ?: return emptyList()
        val rootId = runCatching { DocumentsContract.getTreeDocumentId(tree) }.getOrNull() ?: return emptyList()
        val out = ArrayList<Entry>()
        val stack = ArrayDeque<Pair<String, Int>>().apply { add(rootId to 0) }
        while (stack.isNotEmpty()) {
            coroutineContext.ensureActive()
            val (docId, depth) = stack.removeLast()
            val children = UsbDocs.listChildren(context, volume, docId)
            if (children.any { it.name == ".nomedia" }) continue
            val folderPath = UsbDocs.pathFor(volume, docId)
            for (child in children) {
                if (child.name.startsWith(".")) continue
                if (child.isDirectory) {
                    if (depth < MAX_DEPTH && child.name.lowercase(Locale.ROOT) !in SKIPPED_DIRS) stack.add(child.documentId to depth + 1)
                } else if (extensionOf(child.name) in extensions) {
                    val uri = DocumentsContract.buildDocumentUriUsingTree(tree, child.documentId)
                    out.add(Entry(UsbDocs.pathFor(volume, child.documentId), folderPath, child.name, child.size, child.lastModified, uri))
                }
            }
        }
        return out
    }

    private fun extensionOf(name: String) = name.substringAfterLast('.', "").lowercase(Locale.ROOT)

    private fun buildFile(context: Context, e: Entry, volume: UsbVolume, kind: UsbMediaKind): UsbMediaFile? = try {
        val uri = e.uri ?: return null
        val meta = metaCache.getOrPut("${e.path}|${e.size}|${e.lastModifiedMs}") { readMeta(context, uri, kind) }
        val ext = extensionOf(e.name)
        UsbMediaFile(
            id = idFor(e.path),
            path = e.path,
            displayName = e.name,
            folderPath = e.folderPath,
            bucketId = bucketIdFor(e.folderPath),
            bucketName = e.folderPath.substringAfterLast('/').takeIf { e.folderPath != volume.rootPath } ?: volume.label,
            size = e.size,
            dateModified = e.lastModifiedMs / 1000L,
            mimeType = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
                ?: if (kind == UsbMediaKind.IMAGE) "image/*" else "video/*",
            volumeUuid = volume.uuid,
            uri = uri,
            width = meta.width,
            height = meta.height,
            orientation = meta.orientation,
            durationMs = meta.durationMs,
            sourceModifiedMs = e.lastModifiedMs
        )
    } catch (ex: Exception) {
        Log.w(TAG, "Skipping ${e.path}", ex)
        null
    }

    private fun readMeta(context: Context, uri: Uri, kind: UsbMediaKind): Meta = try {
        val resolver = context.contentResolver
        if (kind == UsbMediaKind.IMAGE) {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            val orientation = runCatching {
                resolver.openInputStream(uri)?.use { input ->
                    when (ExifInterface(input).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                        ExifInterface.ORIENTATION_ROTATE_90, ExifInterface.ORIENTATION_TRANSPOSE -> 90
                        ExifInterface.ORIENTATION_ROTATE_180 -> 180
                        ExifInterface.ORIENTATION_ROTATE_270, ExifInterface.ORIENTATION_TRANSVERSE -> 270
                        else -> 0
                    }
                }
            }.getOrNull() ?: 0
            Meta(opts.outWidth.coerceAtLeast(0), opts.outHeight.coerceAtLeast(0), orientation, 0L)
        } else {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                fun int(key: Int) = retriever.extractMetadata(key)?.toIntOrNull() ?: 0
                val rotation = int(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                val w = int(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                val h = int(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                if (rotation % 180 != 0) Meta(h, w, 0, duration) else Meta(w, h, 0, duration)
            } finally {
                runCatching { retriever.release() }
            }
        }
    } catch (e: Exception) {
        Meta(0, 0, 0, 0L)
    }

    /** Some OEMs index USB drives in MediaStore; those files are already loaded, so skip them here. */
    @Suppress("DEPRECATION")
    private fun mediaStorePaths(context: Context, volume: UsbVolume, kind: UsbMediaKind): Set<String> = try {
        val collection = if (kind == UsbMediaKind.IMAGE) MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                         else MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val paths = HashSet<String>()
        context.contentResolver.query(
            collection,
            arrayOf(MediaStore.MediaColumns.DATA),
            "${MediaStore.MediaColumns.DATA} LIKE ?",
            arrayOf("${volume.rootPath}/%"),
            null
        )?.use { c -> while (c.moveToNext()) c.getString(0)?.let(paths::add) }
        paths
    } catch (_: Exception) {
        emptySet()
    }
}
