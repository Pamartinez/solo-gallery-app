package com.videolibrary.data.work

import android.content.Context
import android.net.Uri
import androidx.work.CoroutineWorker
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.videolibrary.data.cache.VideoThumbnailCache
import com.videolibrary.data.preferences.AppPreferences
import com.videolibrary.data.repository.VideoRepository
import com.videolibrary.data.util.VideoThumbnailExtractor
import com.videolibrary.data.util.FileLogger as Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Background worker that pre-generates video previews for EVERY non-hidden folder, so previews no
 * longer require the user to open each folder first.
 *
 * Runs as a regular (non-foreground) WorkManager job, so it needs no foreground-service permission
 * or notification. If the OS stops it, the next launch re-enqueues it; thumbnails are written to the
 * persistent disk cache and already-cached videos are skipped, so each pass picks up where the last
 * one stopped.
 */
class PreviewGenerationWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val prefs = AppPreferences(applicationContext)
        if (!prefs.backgroundPreviewGenerationEnabled) return@withContext Result.success()

        val cache = VideoThumbnailCache.init(applicationContext)
        val repo = VideoRepository(applicationContext)

        val targets = try {
            val hidden = prefs.hiddenFolderPaths
            fun visible(path: String) = hidden.none { it.isNotEmpty() && path.startsWith(it) }

            // Every (non-hidden) video, in the SAME order the Videos tab displays them, so the
            // backfill generates what the user browses first — instead of arbitrary MediaStore order.
            val allVideos = repo.getVideos(videoSortOption = prefs.videoSortOption).filter { visible(it.path) }
            val byUri = allVideos.associateBy { it.contentUri }

            // COVERS FIRST: the exact preview video each album displays, using the same sort prefs
            // as the UI — so every album gets a cover up front without the user opening/scrolling to
            // it. Then backfill the remaining videos.
            val coverPairs = repo.getFoldersWithIndependentSort(
                folderSortOption = prefs.folderSortOption,
                independentSortEnabled = prefs.independentSortEnabled,
                getFolderSortOption = { bucketId -> prefs.getFolderVideoSortOption(bucketId) },
                getCustomMediaOrder = prefs.folderMediaOrderLookup()
            ).mapNotNull { folder -> folder.latestItemUri?.let { byUri[it] } }
                .map { it.contentUri to it.dateModified }

            val restPairs = allVideos.map { it.contentUri to it.dateModified }

            // Covers first, then the rest; de-duplicated preserving order; skip already-cached.
            LinkedHashSet<Pair<Uri, Long>>(coverPairs.size + restPairs.size)
                .apply { addAll(coverPairs); addAll(restPairs) }
                .filter { (uri, dm) -> !cache.exists(uri, dm) }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to enumerate videos: ${e.message}")
            return@withContext Result.retry()
        }

        if (targets.isEmpty()) return@withContext Result.success()

        val gate = Semaphore(MAX_CONCURRENCY)

        coroutineScope {
            targets.map { (uri, dm) ->
                async {
                    gate.withPermit {
                        if (isStopped) return@withPermit
                        try {
                            if (!cache.exists(uri, dm)) {
                                VideoThumbnailExtractor.extract(applicationContext, uri)
                                    ?.let { cache.put(uri, dm, it) }
                            }
                        } catch (e: Exception) {
                            Log.w(TAG, "Preview generation failed for $uri: ${e.message}")
                        }
                    }
                }
            }.awaitAll()
        }

        Result.success()
    }

    companion object {
        private const val TAG = "PreviewGenerationWorker"
        private const val UNIQUE_NAME = "video_preview_generation"
        private const val MAX_CONCURRENCY = 6

        /**
         * Enqueue the pass. Auto-start on launch should pass [replace] = false (KEEP) so a running
         * pass isn't restarted; the Settings "Generate now" action passes [replace] = true.
         */
        fun enqueue(context: Context, replace: Boolean = false) {
            val request = OneTimeWorkRequestBuilder<PreviewGenerationWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiresBatteryNotLow(true)
                        .build()
                )
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_NAME,
                if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
                request
            )
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_NAME)
        }
    }
}
