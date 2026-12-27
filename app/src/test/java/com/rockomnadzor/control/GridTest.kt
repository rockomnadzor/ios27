package com.rockomnadzor.control

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GridTest {
    private fun valid(places: List<Place>) = places.all { Grid.fits(places, it) }

    @Test fun defaultLayoutHasNoOverlaps() = assertTrue(valid(Grid.default))

    @Test fun savedLayoutReadsBack() = assertEquals(Grid.default, Grid.parse(Grid.format(Grid.default)))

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

    @Test fun outsideIsClamped() = assertTrue(Place("volume", 3, 5) in Grid.move(listOf(Place("volume", 0, 0)), "volume", 9, 9))

    @Test fun fullGridHasNoRoom() {
        val full = (0 until 7).flatMap { row -> (0 until 4).map { Place(Grid.keys.drop(5)[0] + row + it, it, row) } }
        assertNull(Grid.free(full, "gear"))
    }
}
