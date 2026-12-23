package com.rockomnadzor.ioslauncher

import org.junit.Assert.assertEquals
import org.junit.Test

class LayoutTest {
    private val cap = { _: Int -> 3 }
    private fun filled() = Layout().apply { sync(listOf("a", "b", "c", "d"), cap) }

    @Test fun overflowsToNewPage() = assertEquals(listOf(3, 1), filled().pages.map { it.size })

    @Test fun mergesAndTakesOut() {
        val l = filled()
        val folder = l.merge(Item.App("b"), Item.App("a"))!!
        assertEquals(listOf("a", "b"), folder.apps)
        l.takeOut(folder, "b", cap)
        assertEquals(listOf("a", "c", "b"), l.pages[0].map { it.key })
    }

    @Test fun removesUninstalled() {
        val l = filled()
        l.sync(listOf("a", "d"), cap)
        assertEquals(setOf("a", "d"), l.allIds().toSet())
    }

    @Test fun survivesSaving() {
        val l = filled()
        l.merge(Item.App("b"), Item.App("a"))
        l.dock.add(Item.App("z"))
        assertEquals(l.serialize(), Layout.parse(l.serialize()).serialize())
    }
}
