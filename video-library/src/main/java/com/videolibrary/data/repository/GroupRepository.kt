package com.videolibrary.data.repository

import com.videolibrary.data.db.GroupStore
import com.videolibrary.data.model.FolderSortOption
import com.videolibrary.data.preferences.AppPreferences

/**
 * Video-library GroupRepository.
 * Delegates all group logic to the shared [com.common.data.repository.GroupRepository].
 * The only video-specific detail — how to load [FolderItem]s — is supplied via lambda.
 *
 * ⚠️ CRITICAL: Uses getFoldersWithIndependentSort to ensure group previews show
 * album thumbnails that reflect each album's own sort order.
 */
class GroupRepository(
    store: GroupStore,
    videoRepository: VideoRepository,
    preferences: AppPreferences
) : com.common.data.repository.GroupRepository(
    store      = store,
    // Must match the folder list the group view is built from (VideoListViewModel.loadDataCore).
    getFolders = {
        val folderSort = preferences.folderSortOption
        var folders = videoRepository.getFoldersWithIndependentSort(
            folderSortOption = folderSort,
            independentSortEnabled = true,
            getFolderSortOption = { bucketId -> preferences.getFolderVideoSortOption(bucketId) },
            getCustomMediaOrder = preferences.folderMediaOrderLookup()
        )
        if (folderSort == FolderSortOption.CUSTOM_ORDER) {
            val orderMap = preferences.getCustomFolderOrder().withIndex().associate { (i, id) -> id to i }
            if (orderMap.isNotEmpty()) folders = folders.sortedBy { orderMap[it.bucketId] ?: Int.MAX_VALUE }
        }
        folders
    }
)
