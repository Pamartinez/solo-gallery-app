package com.common.data.usb

import android.content.Context
import android.net.Uri
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * On-disk copy of each drive's scan, so reopening the app shows USB content instantly instead of
 * walking the drive again. Keyed by media kind + volume uuid; discarded if the access route changed.
 */
object UsbIndexCache {

    private const val TAG = "UsbIndexCache"
    private const val VERSION = 1

    private fun file(context: Context, kind: UsbMediaKind, volume: UsbVolume) =
        File(File(context.filesDir, "usb_index"), "${kind.name.lowercase()}_${volume.uuid}.json")

    /** Identifies how the cached URIs were built; a different grant or mode makes them invalid. */
    private fun accessKey(volume: UsbVolume) = "${volume.access}|${volume.treeUri}"

    fun load(context: Context, kind: UsbMediaKind, volume: UsbVolume): List<UsbMediaFile>? = try {
        val f = file(context, kind, volume)
        if (!f.exists()) null else {
            val root = JSONObject(f.readText())
            if (root.optInt("version") != VERSION || root.optString("access") != accessKey(volume)) null
            else {
                val arr = root.getJSONArray("files")
                (0 until arr.length()).map { i ->
                    val o = arr.getJSONObject(i)
                    UsbMediaFile(
                        id = o.getLong("id"),
                        path = o.getString("path"),
                        displayName = o.getString("name"),
                        folderPath = o.getString("folder"),
                        bucketId = o.getInt("bucket"),
                        bucketName = o.getString("bucketName"),
                        size = o.getLong("size"),
                        dateModified = o.getLong("modified"),
                        mimeType = o.getString("mime"),
                        volumeUuid = volume.uuid,
                        uri = Uri.parse(o.getString("uri")),
                        width = o.optInt("w"),
                        height = o.optInt("h"),
                        orientation = o.optInt("rot"),
                        durationMs = o.optLong("dur"),
                        sourceModifiedMs = o.optLong("srcModified")
                    )
                }
            }
        }
    } catch (e: Exception) {
        Log.w(TAG, "Ignoring unreadable cache for ${volume.uuid}", e)
        null
    }

    fun save(context: Context, kind: UsbMediaKind, volume: UsbVolume, files: List<UsbMediaFile>) {
        try {
            val arr = JSONArray()
            files.forEach { m ->
                arr.put(JSONObject()
                    .put("id", m.id).put("path", m.path).put("name", m.displayName)
                    .put("folder", m.folderPath).put("bucket", m.bucketId).put("bucketName", m.bucketName)
                    .put("size", m.size).put("modified", m.dateModified).put("mime", m.mimeType)
                    .put("uri", m.uri.toString()).put("w", m.width).put("h", m.height)
                    .put("rot", m.orientation).put("dur", m.durationMs).put("srcModified", m.sourceModifiedMs))
            }
            val root = JSONObject().put("version", VERSION).put("access", accessKey(volume)).put("files", arr)
            val f = file(context, kind, volume)
            f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(root.toString())
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to save cache for ${volume.uuid}", e)
        }
    }

    fun delete(context: Context, uuids: Collection<String>) {
        val dir = File(context.filesDir, "usb_index")
        uuids.forEach { uuid -> dir.listFiles()?.filter { it.name.endsWith("_$uuid.json") }?.forEach { it.delete() } }
    }
}
