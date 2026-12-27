package com.common.data.util

import android.content.Context
import android.content.SharedPreferences
import com.common.data.model.FolderItem
import org.json.JSONObject

/**
 * Remembers the path and name of every folder the app has seen, keyed by bucket id. Bucket ids are
 * derived from the path, so once a folder moves its old id can't be traced back without this; it's
 * what lets [com.common.data.usb.FolderRelinker] match a moved folder by name.
 */
object FolderCatalog {

    data class Entry(val path: String, val name: String)

    private const val PREFS = "folder_catalog"
    private const val KEY_FOLDERS = "folders_json"

    @Volatile private var prefs: SharedPreferences? = null
    @Volatile private var entries: Map<Int, Entry> = emptyMap()

    fun init(context: Context) {
        if (prefs != null) return
        synchronized(this) {
            if (prefs != null) return
            val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            entries = parse(p.getString(KEY_FOLDERS, null))
            prefs = p
        }
    }

    fun entry(bucketId: Int): Entry? = entries[bucketId]

    @Synchronized
    fun record(folders: List<FolderItem>) {
        val updates = folders.filter { it.path.isNotBlank() }
            .associate { it.bucketId to Entry(it.path, it.name) }
            .filter { (id, e) -> entries[id] != e }
        if (updates.isEmpty()) return
        entries = entries + updates
        persist()
    }

    fun toJson(): JSONObject = JSONObject().apply {
        entries.forEach { (id, e) -> put(id.toString(), JSONObject().put("path", e.path).put("name", e.name)) }
    }

    /** Adds a backup's entries; ids come from paths, so the same id always means the same folder. */
    @Synchronized
    fun restoreFromJson(json: JSONObject) {
        entries = parse(json.toString()) + entries
        persist()
    }

    private fun persist() {
        prefs?.edit()?.putString(KEY_FOLDERS, toJson().toString())?.apply()
    }

    private fun parse(raw: String?): Map<Int, Entry> {
        if (raw.isNullOrBlank()) return emptyMap()
        return try {
            val o = JSONObject(raw)
            o.keys().asSequence().mapNotNull { k ->
                val id = k.toIntOrNull() ?: return@mapNotNull null
                val e = o.getJSONObject(k)
                id to Entry(e.optString("path"), e.optString("name"))
            }.toMap()
        } catch (_: Exception) {
            emptyMap()
        }
    }
}
