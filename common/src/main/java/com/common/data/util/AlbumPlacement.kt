package com.common.data.util

import com.common.data.model.FolderItem
import com.common.data.model.FolderSortOption
import com.common.data.model.GroupItem
import com.common.data.preferences.SharedAppPreferences
import com.common.data.repository.GroupRepository
import java.util.Locale

/** Puts a newly created album where the user created it: the root or the (possibly nested) open group. */
object AlbumPlacement {

    /** Bucket id MediaStore and the USB index assign to files directly inside [folderPath]. */
    fun bucketIdForPath(folderPath: String): Int = folderPath.trimEnd('/').lowercase(Locale.ROOT).hashCode()

    fun mixedKeys(items: List<Any>): List<String> = items.mapNotNull {
        when (it) {
            is GroupItem -> "g_${it.groupId}"
            is FolderItem -> "f_${it.bucketId}"
            else -> null
        }
    }

    /**
     * Saved order after adding [newKey] at the top, or null when the container isn't custom-sorted
     * (its own sort places the album). [visibleKeys] seeds a never-reordered container so the
     * existing items keep their current slots.
     */
    fun prependKey(isCustomSort: Boolean, saved: List<String>, visibleKeys: List<String>, newKey: String): List<String>? {
        if (!isCustomSort) return null
        return listOf(newKey) + saved.ifEmpty { visibleKeys }.filter { it != newKey }
    }

    /**
     * Records the album at [folderPath] under [parentGroupId] (null = root) and, for custom-sorted
     * containers, puts it first. Returns the album's bucket id.
     */
    suspend fun place(
        folderPath: String,
        parentGroupId: Long?,
        groupRepository: GroupRepository,
        preferences: SharedAppPreferences,
        rootIsCustomSort: Boolean,
        visibleItems: List<Any>
    ): Int {
        val bucketId = bucketIdForPath(folderPath)
        val key = "f_$bucketId"
        if (parentGroupId != null) {
            groupRepository.addFoldersToGroup(parentGroupId, listOf(bucketId))
            prependKey(
                preferences.getGroupSortOption(parentGroupId) == FolderSortOption.CUSTOM_ORDER,
                preferences.getGroupMixedOrder(parentGroupId), mixedKeys(visibleItems), key
            )?.let { preferences.saveGroupMixedOrder(parentGroupId, it) }
        } else {
            prependKey(rootIsCustomSort, preferences.customMixedOrder, mixedKeys(visibleItems), key)
                ?.let { preferences.customMixedOrder = it }
        }
        return bucketId
    }
}
