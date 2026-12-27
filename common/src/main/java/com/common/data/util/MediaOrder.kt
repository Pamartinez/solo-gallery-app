package com.common.data.util

import java.net.URLDecoder
import java.net.URLEncoder

/**
 * A user's drag-to-reorder order for one album. [paths] runs parallel to [ids] so an item keeps
 * its slot when another app (e.g. Samsung Gallery) recreates the file and MediaStore re-assigns `_ID`.
 */
data class SavedMediaOrder(val ids: List<Long>, val paths: List<String> = emptyList()) {
    val isEmpty: Boolean get() = ids.isEmpty()
}

/** Pure, Android-free custom media order logic shared by image-library and video-library. */
object MediaOrder {

    const val MAX_ALBUMS = 500

    /**
     * Orders [items] by [saved]. Items not in the saved order (new files) go first, newest first,
     * matching how new albums/groups are prepended elsewhere.
     */
    fun <T> apply(items: List<T>, saved: SavedMediaOrder, idOf: (T) -> Long, pathOf: (T) -> String): List<T> {
        if (saved.isEmpty) return items
        val byId = items.associateBy(idOf)
        val byPath = items.filter { pathOf(it).isNotBlank() }.associateBy(pathOf)
        val used = HashSet<Long>()
        val ordered = ArrayList<T>(items.size)
        saved.ids.forEachIndexed { i, id ->
            val item = byId[id] ?: saved.paths.getOrNull(i)?.takeIf { it.isNotBlank() }?.let { byPath[it] }
            if (item != null && used.add(idOf(item))) ordered += item
        }
        return items.filter { idOf(it) !in used } + ordered
    }

    fun <T> move(list: List<T>, fromIndex: Int, toIndex: Int): List<T> {
        if (fromIndex !in list.indices || toIndex !in list.indices || fromIndex == toIndex) return list
        return list.toMutableList().apply { add(toIndex, removeAt(fromIndex)) }
    }

    // ── Persistence codec: "bucketId:v1;v2,bucketId2:v3" (shape required by folder-id remapping) ──

    fun parse(raw: String?): LinkedHashMap<Int, List<String>> {
        val map = LinkedHashMap<Int, List<String>>()
        if (raw.isNullOrBlank()) return map
        for (entry in raw.split(',')) {
            val colon = entry.indexOf(':')
            if (colon <= 0) continue
            val bucketId = entry.substring(0, colon).trim().toIntOrNull() ?: continue
            val body = entry.substring(colon + 1)
            // Empty slots are kept: path lists must stay index-aligned with id lists.
            if (body.isNotEmpty()) map[bucketId] = body.split(';')
        }
        return map
    }

    fun format(map: Map<Int, List<String>>): String =
        map.entries.toList().takeLast(MAX_ALBUMS).joinToString(",") { (k, v) -> "$k:${v.joinToString(";")}" }

    /** Re-inserts [bucketId] at the end so the [MAX_ALBUMS] trim drops the least-recently edited album. */
    fun put(map: LinkedHashMap<Int, List<String>>, bucketId: Int, values: List<String>) {
        map.remove(bucketId)
        if (values.isNotEmpty()) map[bucketId] = values
    }

    fun encodeIds(ids: List<Long>): List<String> = ids.map { it.toString() }
    fun decodeIds(values: List<String>): List<Long> = values.mapNotNull { it.trim().toLongOrNull() }

    fun encodePaths(paths: List<String>): List<String> = paths.map { URLEncoder.encode(it, "UTF-8") }
    fun decodePaths(values: List<String>): List<String> = values.map { URLDecoder.decode(it, "UTF-8") }
}
