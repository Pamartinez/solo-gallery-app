package com.common.data.usb

import android.content.Context
import com.common.data.preferences.SharedAppPreferences
import com.common.data.repository.GroupRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Entry point the apps call; everything USB-related stays off unless [start] is called. */
object UsbStorage {

    fun start(context: Context, kind: UsbMediaKind) {
        UsbMediaIndex.start(context, kind)
    }

    /** Re-reads mounted volumes, e.g. on resume, in case a broadcast was missed while backgrounded. */
    fun refresh(context: Context) {
        if (UsbMediaIndex.isStarted) UsbVolumeMonitor.refresh(context)
    }

    val knownDisconnectedDrives: List<KnownUsbDrive>
        get() {
            val connected = UsbVolumeMonitor.volumes.value.map { it.uuid }.toSet()
            return UsbRegistry.knownDrives.filter { it.uuid !in connected }
        }

    /** Deletes everything remembered about [uuids]: their group memberships, empty groups and hidden-folder entries. */
    suspend fun forgetDrives(
        uuids: Collection<String>,
        groupRepository: GroupRepository,
        preferences: SharedAppPreferences
    ) = withContext(Dispatchers.IO) {
        val removed = UsbRegistry.forget(uuids)
        if (removed.isEmpty()) return@withContext
        UsbMediaIndex.appContext?.let { UsbIndexCache.delete(it, removed.map { d -> d.uuid }) }
        val bucketIds = removed.flatMap { it.folders.keys }.toSet()
        val paths = removed.flatMap { it.folders.values }.toSet()
        UsbRegistry.updatePresence(UsbMediaIndex.allFiles().mapTo(HashSet()) { it.bucketId })
        groupRepository.removeForgottenUsbFolders(bucketIds)
        val hidden = preferences.hiddenFolderPaths
        if (hidden.any { it in paths }) preferences.hiddenFolderPaths = hidden - paths
        paths.forEach { preferences.removeHiddenFolderMeta(it) }
    }

    /** Auto-forgets drives not seen for [UsbRegistry.RETENTION_MS] (90 days). */
    suspend fun purgeExpired(groupRepository: GroupRepository, preferences: SharedAppPreferences) {
        val connected = UsbVolumeMonitor.volumes.value.map { it.uuid }.toSet()
        val expired = UsbRegistry.expiredDrives(connected)
        if (expired.isNotEmpty()) forgetDrives(expired, groupRepository, preferences)
    }
}
