package com.airplaytv.airplay.audio

/** Software decoder for 16-bit Apple Lossless packets; many TVs have no ALAC codec. Not thread-safe. */
class AlacDecoder(private val config: AlacSpecificConfig) {
    init {
        require(config.bitDepth == 16 && config.numChannels in 1..2) { "unsupported ALAC layout" }
        require(config.frameLength in 1..MAX_FRAME) { "unsupported ALAC frame length" }
    }

    private val residual = IntArray(config.frameLength)
    private val channels = Array(2) { IntArray(config.frameLength) }

    /** Returns interleaved little-endian 16-bit PCM. Throws [IllegalArgumentException] on corrupt data. */
    fun decode(packet: ByteArray): ByteArray {
        val bits = BitReader(packet)
        val tag = bits.read(3)
        val stereo = tag == TAG_PAIR
        require(stereo == (config.numChannels == 2) && (stereo || tag == TAG_SINGLE)) { "unexpected ALAC element $tag" }
        bits.read(4 + 12)
        val partial = bits.read(1) == 1
        val shiftedBytes = bits.read(2)
        val raw = bits.read(1) == 1
        require(shiftedBytes == 0) { "shifted samples only occur above 16 bits" }
        val count = if (partial) bits.read(32) else config.frameLength
        require(count in 0..config.frameLength) { "bad ALAC sample count $count" }

        var mixBits = 0
        var mixWeight = 0
        if (raw) {
            for (i in 0 until count) for (c in 0 until config.numChannels) channels[c][i] = bits.readSigned(16)
        } else {
            mixBits = bits.read(8)
            mixWeight = bits.readSigned(8)
            val predictors = List(config.numChannels) { Predictor(bits) }
            val width = 16 + if (stereo) 1 else 0
            predictors.forEachIndexed { c, predictor ->
                readResidual(bits, count, width, config.pb * predictor.riceFactor / 4)
                if (predictor.mode != 0) integrate(residual, residual, count, width)
                predictor.restore(residual, channels[c], count, width)
            }
        }
        return interleave(count, stereo, mixBits, mixWeight)
    }

    private fun interleave(count: Int, stereo: Boolean, mixBits: Int, mixWeight: Int): ByteArray {
        val out = ByteArray(count * config.numChannels * 2)
        var at = 0
        fun put(sample: Int) { out[at++] = sample.toByte(); out[at++] = (sample shr 8).toByte() }
        for (i in 0 until count) {
            val a = channels[0][i]
            if (!stereo) { put(a); continue }
            val b = channels[1][i]
            if (mixWeight == 0) { put(a); put(b) } else {
                val left = a + b - ((mixWeight * b) shr mixBits)
                put(left); put(left - b)
            }
        }
        return out
    }

    /** Adaptive Golomb-Rice residuals, with a run-length mode for near-silence. */
    private fun readResidual(bits: BitReader, count: Int, width: Int, adaptation: Int) {
        var mean = config.mb.toLong()
        var afterRun = 0
        var i = 0
        while (i < count) {
            val k = minOf(31 - Integer.numberOfLeadingZeros((mean shr 9).toInt() + 3), config.kb)
            val coded = readRice(bits, (1 shl k) - 1, k, width)
            val value = coded + afterRun
            residual[i++] = if (value and 1 == 0) value ushr 1 else -((value + 1) ushr 1)
            mean += adaptation.toLong() * value - ((adaptation * mean) shr 9)
            if (coded > 0xFFFF) mean = 0xFFFF
            afterRun = 0
            if (mean < 128 && i < count) {
                val runK = Integer.numberOfLeadingZeros(mean.toInt()) - 24 + ((mean.toInt() + 16) shr 6)
                val run = readRice(bits, ((1 shl runK) - 1) and ((1 shl config.kb) - 1), runK, 16)
                require(run <= count - i) { "ALAC zero run overflows the frame" }
                residual.fill(0, i, i + run)
                i += run
                afterRun = if (run < 0xFFFF) 1 else 0
                mean = 0
            }
        }
    }

    private fun readRice(bits: BitReader, multiplier: Int, k: Int, escapeWidth: Int): Int {
        var prefix = 0
        while (prefix < MAX_PREFIX && bits.read(1) == 1) prefix++
        if (prefix == MAX_PREFIX) return bits.read(escapeWidth)
        if (k <= 1) return prefix * multiplier
        val high = bits.read(k - 1)
        // The last bit is only present when the value is at least 2.
        return prefix * multiplier + if (high == 0) 0 else (high shl 1 or bits.read(1)) - 1
    }

    /** The adaptive FIR predictor for one channel; its coefficients evolve sample by sample. */
    private class Predictor(bits: BitReader) {
        val mode = bits.read(4)
        private val shift = bits.read(4)
        val riceFactor = bits.read(3)
        private val order = bits.read(5)
        private val coefficients = IntArray(order) { bits.readSigned(16) }

        fun restore(input: IntArray, out: IntArray, count: Int, width: Int) {
            if (count == 0) return
            if (order == 0) { input.copyInto(out, 0, 0, count); return }
            if (order == 31) { integrate(input, out, count, width); return }
            integrate(input, out, minOf(count, order + 1), width)
            val half = if (shift > 0) 1 shl (shift - 1) else 0
            for (i in order + 1 until count) {
                val base = out[i - order - 1]
                var sum = 0
                for (j in 0 until order) sum += coefficients[j] * (out[i - 1 - j] - base)
                val error = input[i]
                out[i] = signExtend(error + base + ((sum + half) shr shift), width)
                adapt(error, base, out, i)
            }
        }

        private fun adapt(error: Int, base: Int, out: IntArray, i: Int) {
            val direction = Integer.signum(error)
            if (direction == 0) return
            var remaining = error
            for (j in order - 1 downTo 0) {
                val difference = base - out[i - 1 - j]
                val sign = Integer.signum(difference) * direction
                coefficients[j] = (coefficients[j] - sign).toShort().toInt()
                remaining -= (order - j) * ((sign * difference) shr shift)
                if (remaining * direction <= 0) return
            }
        }
    }

    private class BitReader(private val data: ByteArray) {
        private var position = 0

        fun read(count: Int): Int {
            require(position + count <= data.size * 8) { "ALAC packet ended early" }
            var value = 0
            var left = count
            while (left > 0) {
                val available = 8 - (position and 7)
                val take = minOf(available, left)
                val chunk = ((data[position ushr 3].toInt() and 0xFF) ushr (available - take)) and ((1 shl take) - 1)
                value = (value shl take) or chunk
                position += take
                left -= take
            }
            return value
        }

        fun readSigned(count: Int): Int = signExtend(read(count), count)
    }

    private companion object {
        const val TAG_SINGLE = 0
        const val TAG_PAIR = 1
        const val MAX_PREFIX = 9
        const val MAX_FRAME = 16384

        fun signExtend(value: Int, width: Int): Int = (value shl (32 - width)) shr (32 - width)

        fun integrate(input: IntArray, out: IntArray, count: Int, width: Int) {
            if (count == 0) return
            out[0] = input[0]
            for (i in 1 until count) out[i] = signExtend(input[i] + out[i - 1], width)
        }
    }
}
