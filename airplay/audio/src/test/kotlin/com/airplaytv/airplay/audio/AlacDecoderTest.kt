package com.airplaytv.airplay.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.util.Random
import java.util.zip.InflaterInputStream

/** Checked against packets produced by macOS's own ALAC encoder from a synthetic clip. */
class AlacDecoderTest {
    private val fixture = DataInputStream(InflaterInputStream(javaClass.getResourceAsStream("/alac-fixture.bin")!!))
    private val config = with(fixture) {
        AlacSpecificConfig(readInt(), readUnsignedByte(), readUnsignedByte(), readUnsignedByte(), readUnsignedByte(),
            readUnsignedByte(), readUnsignedByte(), readUnsignedShort(), readInt(), readInt(), readInt())
    }
    private val packets: List<ByteArray>
    private val pcm: ByteArray

    init {
        val count = fixture.readInt()
        val size = fixture.readInt()
        packets = List(count) { ByteArray(fixture.readInt()).also(fixture::readFully) }
        pcm = ByteArray(size).also(fixture::readFully)
    }

    @Test fun `output is bit-exact`() {
        val decoder = AlacDecoder(config)
        val out = ByteArrayOutputStream()
        packets.forEach { out.write(decoder.decode(it)) }
        assertArrayEquals(pcm, out.toByteArray().copyOf(pcm.size))
    }

    @Test fun `corrupt packets fail cleanly and do not poison later ones`() {
        val decoder = AlacDecoder(config)
        val random = Random(1)
        repeat(2000) {
            val bad = packets[it % packets.size].copyOf()
            repeat(8) { bad[random.nextInt(minOf(bad.size, 200))] = random.nextInt().toByte() }
            try { decoder.decode(bad) } catch (_: IllegalArgumentException) { }
        }
        assertThrows(IllegalArgumentException::class.java) { decoder.decode(ByteArray(0)) }
        assertArrayEquals(pcm.copyOf(config.frameLength * 4), decoder.decode(packets[0]))
    }
}
