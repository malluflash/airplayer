package com.airplaytv.airplay.audio

/** Puts packets back in sequence order and decides when to stop waiting for a missing one. */
class AudioPacketQueue(private val lossTimeoutMs: Long = 120) : AutoCloseable {
    sealed interface Item {
        class Packet(val payload: ByteArray, val timestamp: Long) : Item
        data object Lost : Item
    }

    private val slots = arrayOfNulls<Item.Packet>(CAPACITY)
    private val lock = Object()
    private var next = -1 // sequence number to play next; -1 until the first packet
    private var end = 0 // one past the newest packet
    private var closed = false

    /** Stores a packet. Returns the first number and count of any newly discovered gap before it. */
    fun offer(sequence: Int, payload: ByteArray, timestamp: Long): Pair<Int, Int>? = synchronized(lock) {
        if (next < 0) restartAt(sequence)
        val ahead = distance(next, sequence)
        if (ahead in -CAPACITY..-1) return null // already played or given up on
        if (ahead !in 0 until CAPACITY) restartAt(sequence)
        val gap = distance(end, sequence)
        val missing = if (gap > 0) end to gap else null
        slots[sequence % CAPACITY] = Item.Packet(payload, timestamp)
        if (gap >= 0) end = (sequence + 1) and 0xFFFF
        lock.notifyAll()
        missing
    }

    /** Blocks for the next item in order. Null once closed. */
    fun take(): Item? = synchronized(lock) {
        var deadline = 0L
        while (!closed) {
            if (next >= 0 && next != end) {
                val index = next % CAPACITY
                val packet = slots[index]
                val now = System.nanoTime() / 1_000_000
                if (deadline == 0L) deadline = now + lossTimeoutMs
                if (packet != null || now >= deadline) {
                    slots[index] = null
                    next = (next + 1) and 0xFFFF
                    return packet ?: Item.Lost
                }
                lock.wait(deadline - now)
            } else {
                deadline = 0L
                lock.wait()
            }
        }
        null
    }

    /** Forgets everything queued. Playback resumes at [sequence], or at whatever arrives next. */
    fun flush(sequence: Int?) = synchronized(lock) {
        slots.fill(null)
        next = -1
        if (sequence != null) restartAt(sequence and 0xFFFF)
    }

    private fun restartAt(sequence: Int) {
        slots.fill(null)
        next = sequence
        end = sequence
    }

    override fun close() = synchronized(lock) { closed = true; lock.notifyAll() }

    private companion object {
        const val CAPACITY = 512 // a power of two, so slots stay contiguous across the 16-bit wrap

        fun distance(from: Int, to: Int): Int = (to - from).toShort().toInt()
    }
}
