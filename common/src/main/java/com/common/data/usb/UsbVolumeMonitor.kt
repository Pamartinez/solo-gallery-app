package com.common.data.usb

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Environment
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import android.provider.DocumentsContract
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * A mounted removable volume (USB drive / SD card). [uuid] is stable across replugs until reformat.
 *
 * [rootPath] is always `/storage/<uuid>`; for drives the OS keeps private (most USB drives on
 * recent Android) it is a logical path used only as an identity prefix, and real access goes
 * through the SAF tree the user granted ([treeUri]).
 */
data class UsbVolume(
    val uuid: String,
    val label: String,
    val rootPath: String,
    val access: Access,
    val treeUri: Uri? = null
) {
    enum class Access { FILE, SAF, NEEDS_GRANT }

    val isReadable: Boolean get() = access != Access.NEEDS_GRANT
}

/**
 * Tracks mounted removable volumes. Live updates come from both the StorageVolume callback and
 * the legacy MEDIA_* broadcasts, because OEMs are inconsistent about which one fires.
 */
object UsbVolumeMonitor {

    private const val TAG = "UsbVolumeMonitor"
    const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"

    private val _volumes = MutableStateFlow<List<UsbVolume>>(emptyList())
    /** Every mounted removable volume, including ones still waiting for the user's access grant. */
    val volumes: StateFlow<List<UsbVolume>> = _volumes.asStateFlow()

    @Volatile private var started = false

    fun start(context: Context) {
        val app = context.applicationContext
        synchronized(this) {
            if (started) { refresh(app); return }
            started = true
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) = refresh(app)
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_MEDIA_MOUNTED)
            addAction(Intent.ACTION_MEDIA_UNMOUNTED)
            addAction(Intent.ACTION_MEDIA_EJECT)
            addAction(Intent.ACTION_MEDIA_REMOVED)
            addAction(Intent.ACTION_MEDIA_BAD_REMOVAL)
            addDataScheme("file")
        }
        runCatching {
            ContextCompat.registerReceiver(app, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        }.onFailure { Log.e(TAG, "registerReceiver failed", it) }

        runCatching {
            val sm = app.getSystemService(StorageManager::class.java)
            sm.registerStorageVolumeCallback(ContextCompat.getMainExecutor(app),
                object : StorageManager.StorageVolumeCallback() {
                    override fun onStateChanged(volume: StorageVolume) = refresh(app)
                })
        }.onFailure { Log.e(TAG, "registerStorageVolumeCallback failed", it) }

        refresh(app)
    }

    fun refresh(context: Context) {
        val current = query(context.applicationContext)
        if (current != _volumes.value) _volumes.value = current
    }

    /** The raw [StorageVolume] for [uuid], needed to open the system access-grant screen. */
    fun storageVolume(context: Context, uuid: String): StorageVolume? = runCatching {
        context.getSystemService(StorageManager::class.java).storageVolumes.firstOrNull { it.uuid == uuid }
    }.getOrNull()

    /** Persists a tree grant returned by the system picker. Returns false if it isn't on a removable volume. */
    fun acceptGrant(context: Context, treeUri: Uri): Boolean {
        if (treeUri.authority != EXTERNAL_STORAGE_AUTHORITY) return false
        val uuid = runCatching { DocumentsContract.getTreeDocumentId(treeUri).substringBefore(':') }.getOrNull()
        if (uuid.isNullOrEmpty() || uuid == "primary") return false
        return try {
            context.contentResolver.takePersistableUriPermission(
                treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
            refresh(context)
            true
        } catch (e: Exception) {
            Log.e(TAG, "takePersistableUriPermission failed", e)
            false
        }
    }

    private fun query(context: Context): List<UsbVolume> = try {
        val sm = context.getSystemService(StorageManager::class.java)
        val grants = context.contentResolver.persistedUriPermissions
            .filter { it.isReadPermission && it.uri.authority == EXTERNAL_STORAGE_AUTHORITY }
            .map { it.uri }
        sm.storageVolumes
            .filter { v ->
                v.isRemovable && !v.isPrimary &&
                    (v.state == Environment.MEDIA_MOUNTED || v.state == Environment.MEDIA_MOUNTED_READ_ONLY)
            }
            .mapNotNull { v ->
                val dir = v.directory
                val uuid = v.uuid ?: dir?.name ?: return@mapNotNull null
                val label = v.getDescription(context) ?: uuid
                val rootPath = "/storage/$uuid"
                val tree = grants.firstOrNull { g ->
                    runCatching { DocumentsContract.getTreeDocumentId(g).substringBefore(':') == uuid }.getOrDefault(false)
                }
                when {
                    dir != null && dir.absolutePath == rootPath && dir.canRead() && File(rootPath).list() != null ->
                        UsbVolume(uuid, label, rootPath, UsbVolume.Access.FILE)
                    tree != null -> UsbVolume(uuid, label, rootPath, UsbVolume.Access.SAF, tree)
                    else -> UsbVolume(uuid, label, rootPath, UsbVolume.Access.NEEDS_GRANT)
                }
            }
            .sortedBy { it.rootPath }
    } catch (e: Exception) {
        Log.e(TAG, "Failed to query storage volumes", e)
        emptyList()
    }

    fun volumeForPath(path: String?): UsbVolume? {
        if (path.isNullOrBlank()) return null
        return _volumes.value.firstOrNull { path == it.rootPath || path.startsWith(it.rootPath + "/") }
    }

    fun isUsbPath(path: String?): Boolean = volumeForPath(path) != null

    /** Re-checks the OS directly, so a drive pulled mid-operation is noticed before the callback fires. */
    fun isStillMounted(context: Context, volume: UsbVolume): Boolean =
        query(context.applicationContext).any { it.uuid == volume.uuid && it.isReadable }
}
