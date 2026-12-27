package com.common.data.usb

import android.content.Context
import android.os.Environment
import com.common.data.model.FolderItem
import com.common.data.preferences.SharedAppPreferences
import com.common.data.repository.GroupRepository
import com.common.data.util.FolderCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Moves groups, orders, sort/view settings and hidden state from an internal folder that no longer
 * exists to the USB folder it was moved to — for live data and for restored backups alike.
 *
 * Matching, in order:
 *  1. Same relative path: `Internal/DCIM/Trip` ↔ `USB/DCIM/Trip` (works for any backup, since bucket
 *     ids are a hash of the path).
 *  2. Same folder name, only when exactly one missing folder and exactly one new USB folder share it
 *     (needs [FolderCatalog], so only for folders seen since it was introduced).
 * A folder is never relinked while its old internal location still exists.
 */
object FolderRelinker {

    /** Returns how many folders were relinked; callers reload their data when it's > 0. */
    suspend fun relink(
        context: Context,
        folders: List<FolderItem>,
        groupRepository: GroupRepository,
        preferences: SharedAppPreferences
    ): Int = withContext(Dispatchers.IO) {
        FolderCatalog.init(context)
        FolderCatalog.record(folders)
        UsbRegistry.init(context)

        val presentIds = folders.mapTo(HashSet()) { it.bucketId }
        val referenced = groupRepository.getGroupedBucketIds() + preferences.referencedFolderIds()
        val orphans = referenced.filterTo(HashSet()) { it !in presentIds && !UsbRegistry.isUsbBucket(it) }
        if (orphans.isEmpty()) return@withContext 0

        val candidates = folders.filter { it.bucketId !in referenced && UsbVolumeMonitor.isUsbPath(it.path) }
        if (candidates.isEmpty()) return@withContext 0

        @Suppress("DEPRECATION")
        val internalRoot = Environment.getExternalStorageDirectory().absolutePath
        val mapping = LinkedHashMap<Int, Int>()
        val pathChanges = HashMap<String, String>()

        for (folder in candidates) {
            val volume = UsbVolumeMonitor.volumeForPath(folder.path) ?: continue
            val relative = folder.path.removePrefix(volume.rootPath).trim('/')
            if (relative.isEmpty()) continue
            val oldPath = "$internalRoot/$relative"
            val oldId = oldPath.lowercase(Locale.ROOT).hashCode()
            if (oldId in orphans && oldId !in mapping) {
                mapping[oldId] = folder.bucketId
                pathChanges[oldPath] = folder.path
            }
        }

        val unmatched = candidates.filter { it.bucketId !in mapping.values }
        val usbByName = unmatched.groupBy { it.name.lowercase(Locale.ROOT) }
        val orphansByName = (orphans - mapping.keys)
            .mapNotNull { id -> FolderCatalog.entry(id)?.let { id to it } }
            .groupBy { it.second.name.lowercase(Locale.ROOT) }
        for ((name, missing) in orphansByName) {
            val target = usbByName[name]?.singleOrNull() ?: continue
            val (oldId, entry) = missing.singleOrNull() ?: continue
            mapping[oldId] = target.bucketId
            pathChanges[entry.path] = target.path
        }

        if (mapping.isEmpty()) return@withContext 0
        groupRepository.remapFolderIds(mapping)
        preferences.remapFolderIds(mapping, pathChanges)
        val n = mapping.size
        UsbNotices.post("Linked $n ${if (n == 1) "folder" else "folders"} to the USB drive")
        n
    }
}
