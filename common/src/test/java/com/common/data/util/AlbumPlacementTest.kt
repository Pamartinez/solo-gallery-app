package com.common.data.util

import com.common.data.usb.UsbMediaScanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale

class AlbumPlacementTest {

    @Test
    fun bucketId_matchesMediaStoreAndUsbFormula() {
        val path = "/storage/emulated/0/DCIM/Trip 2026"
        assertEquals(path.lowercase(Locale.ROOT).hashCode(), AlbumPlacement.bucketIdForPath(path))
        assertEquals(AlbumPlacement.bucketIdForPath(path), AlbumPlacement.bucketIdForPath("$path/"))
        assertEquals(UsbMediaScanner.bucketIdFor("/storage/1234-ABCD/DCIM/Trip"), AlbumPlacement.bucketIdForPath("/storage/1234-ABCD/DCIM/Trip"))
    }

    @Test
    fun customSortedContainer_putsAlbumFirst() {
        assertEquals(listOf("f_9", "g_1", "f_2"), AlbumPlacement.prependKey(true, listOf("g_1", "f_2"), emptyList(), "f_9"))
    }

    @Test
    fun neverReorderedContainer_seedsFromVisibleOrder() {
        assertEquals(listOf("f_9", "f_3", "g_1"), AlbumPlacement.prependKey(true, emptyList(), listOf("f_3", "g_1"), "f_9"))
    }

    @Test
    fun otherSort_leavesSavedOrderAlone() {
        assertNull(AlbumPlacement.prependKey(false, listOf("g_1"), listOf("g_1"), "f_9"))
    }

    @Test
    fun existingKey_isMovedNotDuplicated() {
        assertEquals(listOf("f_9", "g_1"), AlbumPlacement.prependKey(true, listOf("g_1", "f_9"), emptyList(), "f_9"))
    }
}
