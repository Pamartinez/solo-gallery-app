package com.common.data.usb

import android.content.Context
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * In-memory index of the media on every connected USB drive, for one media kind per app process.
 * Repositories read it synchronously and merge it with their MediaStore results.
 */
object UsbMediaIndex {

    private const val TAG = "UsbMediaIndex"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _filesByVolume = MutableStateFlow<Map<String, List<UsbMediaFile>>>(emptyMap())

    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    /** Fires whenever USB content appears, changes or disappears. */
    private val _changes = MutableSharedFlow<Unit>(extraBufferCapacity = 16)
    val changes: SharedFlow<Unit> = _changes.asSharedFlow()

    private val _removed = MutableSharedFlow<List<UsbVolume>>(extraBufferCapacity = 16)
    val removed: SharedFlow<List<UsbVolume>> = _removed.asSharedFlow()

    private val rescanRequests = MutableStateFlow(0)

    @Volatile private var started = false
    @Volatile private var byId: Map<Long, UsbMediaFile> = emptyMap()
    @Volatile private var byUri: Map<Uri, UsbMediaFile> = emptyMap()
    @Volatile private var folderPaths: Map<Int, String> = emptyMap()

    val isStarted: Boolean get() = started

    @Volatile var appContext: Context? = null
        private set

    fun start(context: Context, kind: UsbMediaKind) {
        val app = context.applicationContext
        appContext = app
        UsbRegistry.init(app)
        synchronized(this) {
            if (started) { UsbVolumeMonitor.refresh(app); return }
            started = true
        }
        UsbRegistry.updatePresence(emptySet())
        UsbVolumeMonitor.start(app)

        scope.launch {
            var lastVolumes = emptyList<UsbVolume>()
            var scannedGeneration = 0
            val verified = HashSet<String>()
            combine(UsbVolumeMonitor.volumes, rescanRequests) { v, g -> v to g }
                .collectLatest { (volumes, generation) ->
                    val uuids = volumes.map { it.uuid }.toSet()
                    val gone = lastVolumes.filter { it.uuid !in uuids }
                    lastVolumes = volumes
                    val readable = volumes.filter { it.isReadable }
                    val readableUuids = readable.map { it.uuid }.toSet()
                    verified.retainAll(readableUuids)

                    if (_filesByVolume.value.keys.any { it !in readableUuids }) {
                        _filesByVolume.value = _filesByVolume.value.filterKeys { it in readableUuids }
                        publish()
                    }
                    if (gone.isNotEmpty()) {
                        _removed.tryEmit(gone)
                        UsbNotices.post("USB removed")
                    }
                    UsbRegistry.touch(readableUuids)

                    val toScan = if (generation != scannedGeneration) readable
                                 else readable.filter { it.uuid !in verified }
                    if (toScan.isEmpty()) return@collectLatest

                    // Saved index first: content shows instantly and the re-check below runs silently.
                    for (volume in toScan) {
                        if (volume.uuid in _filesByVolume.value) continue
                        val cached = UsbIndexCache.load(app, kind, volume) ?: continue
                        UsbMediaScanner.seed(cached)
                        _filesByVolume.value = _filesByVolume.value + (volume.uuid to cached)
                        publish()
                    }

                    // The pill only shows while a drive with nothing on screen yet is being read.
                    _scanning.value = toScan.any { it.uuid !in _filesByVolume.value }
                    try {
                        for (volume in toScan) if (scanVolume(app, volume, kind)) verified.add(volume.uuid)
                        scannedGeneration = generation
                    } finally {
                        _scanning.value = false
                    }
                }
        }
    }

    /** Returns true when the volume was fully read. */
    private suspend fun scanVolume(context: Context, volume: UsbVolume, kind: UsbMediaKind): Boolean {
        try {
            val files = UsbMediaScanner.scan(context, volume, kind)
            if (!UsbVolumeMonitor.isStillMounted(context, volume)) return false
            UsbRegistry.recordScan(volume, files.groupBy { it.bucketId }.mapValues { it.value.first().folderPath })
            if (_filesByVolume.value[volume.uuid] != files) {
                _filesByVolume.value = _filesByVolume.value + (volume.uuid to files)
                publish()
            }
            UsbIndexCache.save(context, kind, volume, files)
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Scan failed for ${volume.rootPath}", e)
            return false
        }
    }

    private fun publish() {
        val all = _filesByVolume.value.values.flatten()
        byId = all.associateBy { it.id }
        byUri = all.associateBy { it.uri }
        folderPaths = all.associate { it.bucketId to it.folderPath }
        UsbRegistry.updatePresence(folderPaths.keys)
        _changes.tryEmit(Unit)
    }

    /** Call after the app writes to / deletes from a USB drive. */
    fun rescan() {
        if (started) rescanRequests.value++
    }

    fun allFiles(): List<UsbMediaFile> = byId.values.toList()

    fun fileById(id: Long): UsbMediaFile? = byId[id]

    fun fileByUri(uri: Uri): UsbMediaFile? = byUri[uri]

    fun folderPath(bucketId: Int): String? = folderPaths[bucketId]

    fun isUsbFolder(bucketId: Int): Boolean = bucketId in folderPaths
}
