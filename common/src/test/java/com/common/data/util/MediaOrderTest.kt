package com.common.data.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaOrderTest {

    private data class Item(val id: Long, val name: String, val date: Long, val path: String = "/DCIM/A/$name.jpg")

    private val a = Item(1, "A", 50)
    private val b = Item(2, "B", 40)
    private val c = Item(3, "C", 30)
    private val d = Item(4, "D", 20)
    private val e = Item(5, "E", 10)
    private val all = listOf(a, b, c, d, e)

    private fun custom(items: List<Item>, saved: SavedMediaOrder) = MediaOrder.apply(items, saved, { it.id }, { it.path })
    private fun saved(items: List<Item>) = SavedMediaOrder(items.map { it.id }, items.map { it.path })
    private fun names(items: List<Item>) = items.joinToString(",") { it.name }

    /** Mirrors SharedAppPreferences: one prefs string per key, re-parsed on every read. */
    private class FakeStore {
        var ids: String? = null
        var paths: String? = null
        fun save(bucketId: Int, order: SavedMediaOrder) {
            val idMap = MediaOrder.parse(ids)
            val pathMap = MediaOrder.parse(paths)
            MediaOrder.put(idMap, bucketId, MediaOrder.encodeIds(order.ids))
            MediaOrder.put(pathMap, bucketId, MediaOrder.encodePaths(order.paths))
            ids = MediaOrder.format(idMap)
            paths = MediaOrder.format(pathMap)
        }
        fun load(bucketId: Int) = SavedMediaOrder(
            MediaOrder.decodeIds(MediaOrder.parse(ids)[bucketId].orEmpty()),
            MediaOrder.decodePaths(MediaOrder.parse(paths)[bucketId].orEmpty())
        )
    }

    @Test
    fun acceptanceSequence_orderSurvivesSortSwitchesRestartAndNavigation() {
        val store = FakeStore()
        store.save(10, saved(all))
        val shown = MediaOrder.move(custom(all, store.load(10)), 4, 1)
        assertEquals("A,E,B,C,D", names(shown))
        store.save(10, saved(shown))

        assertEquals("A,B,C,D,E", names(all.sortedBy { it.name }))           // Name sort
        assertEquals("E,D,C,B,A", names(all.sortedBy { it.date }))           // Date sort
        val dateDesc = all.sortedByDescending { it.date }                    // what MediaStore returns
        assertEquals("A,E,B,C,D", names(custom(dateDesc, store.load(10))))   // back to Custom

        val reopened = FakeStore().apply { ids = store.ids; paths = store.paths }   // app restart
        assertEquals("A,E,B,C,D", names(custom(dateDesc.shuffled(), reopened.load(10))))

        store.save(20, saved(listOf(c, a)))                                  // another album
        assertEquals("A,E,B,C,D", names(custom(dateDesc, store.load(10))))
        assertEquals("C,A", names(custom(listOf(a, c), store.load(20))))
    }

    @Test
    fun newItemsGoFirst_deletedItemsDropOut() {
        val order = saved(listOf(a, e, b))
        val f = Item(6, "F", 60)
        assertEquals("F,A,E", names(custom(listOf(a, e, f), order)))
    }

    @Test
    fun itemRecreatedWithNewId_keepsItsSlotByPath() {
        val order = saved(listOf(a, e, b))
        val editedE = e.copy(id = 99)
        assertEquals("A,E,B", names(custom(listOf(b, editedE, a), order)))
    }

    @Test
    fun legacyOrderWithoutPaths_stillApplies() {
        assertEquals("C,A,B", names(custom(listOf(a, b, c), SavedMediaOrder(listOf(3, 1, 2)))))
    }

    @Test
    fun move_ignoresOutOfRangeIndices() {
        assertEquals(all, MediaOrder.move(all, 0, 9))
        assertEquals(all, MediaOrder.move(all, -1, 2))
    }

    @Test
    fun pathsWithSeparators_roundTrip() {
        val store = FakeStore()
        val odd = listOf("/DCIM/a,b:c;d/x y%.jpg", "")
        store.save(7, SavedMediaOrder(listOf(1, 2), odd))
        assertEquals(odd, store.load(7).paths)
        assertEquals(listOf(1L, 2L), store.load(7).ids)
    }

    @Test
    fun moreThanFiftyAlbums_allKept_andOldestDroppedPastLimit() {
        val store = FakeStore()
        (1..MediaOrder.MAX_ALBUMS + 1).forEach { store.save(it, SavedMediaOrder(listOf(it.toLong()))) }
        assertTrue(store.load(1).isEmpty)
        assertEquals(listOf(60L), store.load(60).ids)
        store.save(2, SavedMediaOrder(listOf(22)))                          // re-saving refreshes recency
        store.save(9999, SavedMediaOrder(listOf(1)))
        assertEquals(listOf(22L), store.load(2).ids)
    }

    @Test
    fun emptyOrder_clearsAlbum() {
        val store = FakeStore()
        store.save(3, SavedMediaOrder(listOf(1, 2)))
        store.save(3, SavedMediaOrder(emptyList()))
        assertTrue(store.load(3).isEmpty)
    }

    @Test
    fun orderSurvivesMovingAnItemOut_afterReorderToggleOff() {
        val store = FakeStore()
        val shown = MediaOrder.move(MediaOrder.move(MediaOrder.move(all, 4, 0), 4, 0), 4, 0)
        assertEquals("C,D,E,A,B", names(shown))
        store.save(10, saved(shown))
        // Toggle off saves nothing; moving B out leaves the album with A,C,D,E in date order.
        val remaining = all.filter { it != b }.sortedByDescending { it.date }
        assertEquals("C,D,E,A", names(custom(remaining, store.load(10))))
    }

    @Test
    fun copyingAnItemIn_putsItFirstAndKeepsTheRest() {
        val store = FakeStore()
        store.save(10, saved(listOf(a, e, b, c, d)))
        val f = Item(6, "F", 60)
        assertEquals("F,A,E,B,C,D", names(custom((all + f).sortedByDescending { it.date }, store.load(10))))
    }
}
