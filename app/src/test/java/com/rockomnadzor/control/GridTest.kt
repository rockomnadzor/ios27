package com.rockomnadzor.control

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GridTest {
    private fun valid(places: List<Place>) = places.all { Grid.fits(places, it) }

    @Test fun defaultLayoutHasNoOverlaps() = assertTrue(valid(Grid.default))

    @Test fun savedLayoutReadsBack() = assertEquals(Grid.default, Grid.parse(Grid.format(Grid.default)))

    @Test fun oldFormatStillReads() = assertEquals(listOf(Place("net", 0, 0)), Grid.parse("net:0,0"))

    @Test fun appShortcutsAreKept() =
        assertEquals(listOf(Place("app@org.telegram.messenger", 1, 2, 2, 2)),
            Grid.parse("app@org.telegram.messenger:1,2,2,2"))

    @Test fun unknownSizeFallsBack() = assertEquals(listOf(Place("torch", 0, 0, 1, 1)), Grid.parse("torch:0,0,3,3"))

    @Test fun emptyLayoutStaysEmpty() = assertTrue(Grid.parse("").isEmpty())

    @Test fun movingOntoAnotherSwaps() {
        val moved = Grid.move(Grid.default, "torch", 1, 4)
        assertTrue(Place("torch", 1, 4) in moved)
        assertTrue(Place("record", 0, 4) in moved)
        assertTrue(valid(moved))
    }

    @Test fun bigTileDisplacesSmallOnes() {
        val moved = Grid.move(Grid.default, "net", 0, 4)
        assertTrue(Place("net", 0, 4) in moved)
        assertEquals(Grid.default.size, moved.size)
        assertTrue(valid(moved))
    }

    @Test fun resizePicksAllowedSizeAndKeepsEverything() {
        val grown = Grid.resize(Grid.default, "torch", 2, 2)
        assertTrue(grown.any { it.key == "torch" && it.w == 2 && it.h == 2 })
        assertEquals(Grid.default.size, grown.size)
        assertTrue(valid(grown))
    }

    @Test fun resizeWithoutRoomChangesNothing() {
        val full = (0 until 7).flatMap { row -> (0 until 4).map { Place("app@a.$row.$it", it, row) } }
        assertEquals(full, Grid.resize(full, "app@a.0.0", 2, 2))
        assertNull(Grid.free(full, "gear"))
    }

    @Test fun outsideIsClamped() = assertTrue(Place("volume", 3, 5) in Grid.move(listOf(Place("volume", 0, 0)), "volume", 9, 9))
}
