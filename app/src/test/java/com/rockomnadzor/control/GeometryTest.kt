package com.rockomnadzor.control

import org.junit.Assert.assertEquals
import org.junit.Test

class GeometryTest {
    @Test fun nearestEdgeWins() {
        assertEquals(Geometry.LEFT, Geometry.edge(10f, 900f, 1080f, 2400f))
        assertEquals(Geometry.RIGHT, Geometry.edge(1000f, 900f, 1080f, 2400f))
        assertEquals(Geometry.TOP, Geometry.edge(500f, 40f, 1080f, 2400f))
        assertEquals(Geometry.BOTTOM, Geometry.edge(500f, 2300f, 1080f, 2400f))
    }

    @Test fun handleStaysOnScreen() {
        assertEquals(0, Geometry.offset(0f, 1000, 300))
        assertEquals(700, Geometry.offset(1f, 1000, 300))
        assertEquals(350, Geometry.offset(0.5f, 1000, 300))
        assertEquals(0, Geometry.offset(0.5f, 100, 300))
    }

    @Test fun scanResultsAreParsed() {
        val output = """
                BSSID              Frequency      RSSI           Age(sec)     SSID                                 Flags
              aa:bb:cc:dd:ee:01       2437    -70            1.234     My Home Net                      [WPA2-PSK-CCMP][ESS]
              aa:bb:cc:dd:ee:02       5180    -40(0:-42/1:-45)   >1000.0     My Home Net                      [WPA2-PSK-CCMP][ESS]
              aa:bb:cc:dd:ee:03       2412    -55            0.5       Cafe                             [ESS]
        """
        val found = Geometry.networks(output)
        assertEquals(listOf("My Home Net", "Cafe"), found.map { it.name })
        assertEquals(listOf(true, false), found.map { it.locked })
        assertEquals(-40, found[0].level)
    }
}
