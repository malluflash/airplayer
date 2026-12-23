package com.airplaytv.airplay.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.concurrent.thread

class AudioPacketQueueTest {
    private val queue = AudioPacketQueue(lossTimeoutMs = 40)
    private fun offer(sequence: Int) = queue.offer(sequence and 0xFFFF, byteArrayOf(sequence.toByte()), 0)
    private fun take(): Int? = when (val item = queue.take()) {
        is AudioPacketQueue.Item.Packet -> item.payload[0].toInt() and 0xFF
        AudioPacketQueue.Item.Lost -> -1
        null -> null
    }

    @Test fun `reorders across the sequence wrap and reports the gap once`() {
        assertNull(offer(65534))
        assertEquals(65535 to 2, offer(65537))
        assertNull(offer(65536))
        assertNull(offer(65535))
        assertEquals(listOf(254, 255, 0, 1), List(4) { take() })
    }

    @Test fun `gives up on a missing packet, then ignores it if it turns up late`() {
        offer(10); offer(12)
        assertEquals(listOf(10, -1, 12), List(3) { take() })
        offer(11); offer(13)
        assertEquals(13, take())
    }

    @Test fun `flush drops what is queued and refuses stragglers from before it`() {
        offer(10); offer(11)
        queue.flush(20)
        offer(12); offer(20)
        assertEquals(20, take())
    }

    @Test fun `a jump far ahead restarts instead of waiting for thousands of packets`() {
        offer(10); offer(5000)
        assertEquals(5000 and 0xFF, take())
    }

    @Test(timeout = 5000) fun `close releases a waiting reader`() {
        thread { Thread.sleep(50); queue.close() }
        assertNull(queue.take())
    }
}
