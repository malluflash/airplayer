package com.airplaytv.core.plist

import org.junit.Assert.assertEquals
import org.junit.Test

class PlistCodecTest {

    @Test
    fun `round trips string, number and boolean fields`() {
        val encoded = PlistCodec.encodeBinary(
            mapOf(
                "deviceID" to "AA:BB:CC:DD:EE:FF",
                "features" to 12345L,
                "pw" to false,
            ),
        )

        val decoded = PlistCodec.decode(encoded)

        assertEquals("AA:BB:CC:DD:EE:FF", decoded["deviceID"])
        assertEquals(12345L, (decoded["features"] as Number).toLong())
        assertEquals(false, decoded["pw"])
    }
}
