package com.common.data.usb

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** A USB drive the app has seen, with the folders (bucket ids) it held at the last scan. */
data class KnownUsbDrive(
    val uuid: String,
    val label: String,
    val lastSeen: Long,
    val folders: Map<Int, String>
)

/**
 * Remembers every USB drive and its folders so groups, orders and sort survive while the drive is
 * unplugged, and so a backup restored without the drive still knows which folders are USB ones.
 */
object UsbRegistry {

    private const val PREFS = "usb_registry"
    private const val KEY_DRIVES = "drives_json"
    const val RETENTION_MS = 90L * 24 * 60 * 60 * 1000

    @Volatile private var prefs: SharedPreferences? = null
    @Volatile private var drives: Map<String, KnownUsbDrive> = emptyMap()

    /** Bucket ids of remembered USB folders that are not on screen right now (drive out or not scanned yet). */
    @Volatile var absentBucketIds: Set<Int> = emptySet()
        private set

    /** Groups currently hidden because every folder in them is an absent USB folder. Set by GroupRepository. */
    @Volatile var absentGroupIds: Set<Long> = emptySet()

    fun init(context: Context) {
        if (prefs != null) return
        synchronized(this) {
            if (prefs != null) return
            val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            drives = parse(p.getString(KEY_DRIVES, null))
            prefs = p
        }
    }

    val knownDrives: List<KnownUsbDrive> get() = drives.values.sortedByDescending { it.lastSeen }

    fun isUsbBucket(bucketId: Int): Boolean = drives.values.any { bucketId in it.folders }

    fun driveForBucket(bucketId: Int): KnownUsbDrive? = drives.values.firstOrNull { bucketId in it.folders }

    @Synchronized
    fun recordScan(volume: UsbVolume, folders: Map<Int, String>, now: Long = System.currentTimeMillis()) {
        drives = drives + (volume.uuid to KnownUsbDrive(volume.uuid, volume.label, now, folders))
        persist()
    }

    @Synchronized
    fun touch(uuids: Collection<String>, now: Long = System.currentTimeMillis()) {
        if (uuids.isEmpty()) return
        drives = drives.mapValues { (uuid, d) -> if (uuid in uuids) d.copy(lastSeen = now) else d }
        persist()
    }

    /** Removes drives and returns them so callers can clean up their groups / orders. */
    @Synchronized
    fun forget(uuids: Collection<String>): List<KnownUsbDrive> {
        val removed = drives.values.filter { it.uuid in uuids }
        if (removed.isEmpty()) return emptyList()
        drives = drives - uuids.toSet()
        persist()
        return removed
    }

    fun expiredDrives(connected: Set<String>, now: Long = System.currentTimeMillis()): List<String> =
        drives.values.filter { it.uuid !in connected && now - it.lastSeen > RETENTION_MS }.map { it.uuid }

    fun updatePresence(presentBucketIds: Set<Int>) {
        absentBucketIds = drives.values.flatMap { it.folders.keys }.filterTo(HashSet()) { it !in presentBucketIds }
    }

    fun isAbsentKey(key: String): Boolean = when {
        key.startsWith("f_") -> key.removePrefix("f_").toIntOrNull()?.let { it in absentBucketIds } == true
        key.startsWith("g_") -> key.removePrefix("g_").toLongOrNull()?.let { it in absentGroupIds } == true
        else -> false
    }

    // ── Backup ───────────────────────────────────────────────────────────

    fun toJson(): JSONArray = JSONArray().apply { drives.values.forEach { put(driveToJson(it)) } }

    /** Merges drives from a backup; keeps whichever copy was seen most recently. */
    @Synchronized
    fun restoreFromJson(array: JSONArray) {
        val restored = parse(array.toString())
        drives = (drives.keys + restored.keys).associateWith { uuid ->
            val a = drives[uuid]; val b = restored[uuid]
            when {
                a == null -> b!!
                b == null -> a
                else -> if (a.lastSeen >= b.lastSeen) a else b
            }
        }
        persist()
        updatePresence(UsbMediaIndex.allFiles().mapTo(HashSet()) { it.bucketId })
    }

    private fun persist() {
        prefs?.edit()?.putString(KEY_DRIVES, toJson().toString())?.apply()
    }

    private fun driveToJson(d: KnownUsbDrive) = JSONObject().apply {
        put("uuid", d.uuid)
        put("label", d.label)
        put("lastSeen", d.lastSeen)
        put("folders", JSONArray().apply {
            d.folders.forEach { (id, path) -> put(JSONObject().put("bucketId", id).put("path", path)) }
        })
    }

    private fun parse(raw: String?): Map<String, KnownUsbDrive> {
        if (raw.isNullOrBlank()) return emptyMap()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).associate { i ->
                val o = arr.getJSONObject(i)
                val f = o.optJSONArray("folders") ?: JSONArray()
                val folders = (0 until f.length()).associate { j ->
                    val fo = f.getJSONObject(j)
                    fo.getInt("bucketId") to fo.optString("path")
                }
                val uuid = o.getString("uuid")
                uuid to KnownUsbDrive(uuid, o.optString("label", uuid), o.optLong("lastSeen"), folders)
            }
        } catch (_: Exception) {
            emptyMap()
        }
    }
}

/** Keeps saved keys of absent USB folders/groups in place when an order is re-saved without them. */
object UsbOrderPreserver {
    fun merge(old: List<String>, new: List<String>): List<String> {
        if (old.isEmpty()) return new
        val result = new.toMutableList()
        val present = result.toHashSet()
        var insertAt = 0
        for (key in old) {
            if (key in present) {
                insertAt = result.indexOf(key) + 1
            } else if (UsbRegistry.isAbsentKey(key)) {
                result.add(insertAt, key)
                present.add(key)
                insertAt++
            }
        }
        return result
    }

    fun mergeGroupIds(old: List<Long>, new: List<Long>): List<Long> =
        merge(old.map { "g_$it" }, new.map { "g_$it" }).mapNotNull { it.removePrefix("g_").toLongOrNull() }
}
