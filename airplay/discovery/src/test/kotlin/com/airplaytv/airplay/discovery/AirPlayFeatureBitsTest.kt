package com.airplaytv.airplay.discovery

import org.junit.Assert.assertEquals
import org.junit.Test

class AirPlayFeatureBitsTest {
    @Test fun `default profile encodes to the expected words`() =
        assertEquals("0x5A7FFEF7,0x0", encodeFeatureBits(AirPlayFeatureBits.DEFAULT_PROFILE))

    @Test fun `high bits land in the second word`() =
        assertEquals("0x1,0x40", encodeFeatureBits(setOf(0, 38)))
}
