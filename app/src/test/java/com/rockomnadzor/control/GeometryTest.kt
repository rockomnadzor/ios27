package com.rockomnadzor.control

import org.junit.Assert.assertEquals
import org.junit.Test

class GeometryTest {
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
