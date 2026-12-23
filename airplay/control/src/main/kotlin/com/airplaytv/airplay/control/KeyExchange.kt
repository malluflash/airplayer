package com.airplaytv.airplay.control

/**
 * One connection's `fp-setup` exchange. An interface so the protocol code stays
 * plain JVM, testable without the native library. Methods return null when the
 * sender's data is malformed or out of order.
 */
interface KeyExchange : AutoCloseable {
    /** 16-byte first message -> 142-byte reply. */
    fun setup(request: ByteArray): ByteArray?

    /** 164-byte second message -> 32-byte reply. */
    fun handshake(request: ByteArray): ByteArray?

    /** 72-byte wrapped session key (`ekey`) -> 16-byte key. Only valid after [handshake]. */
    fun unwrap(wrappedKey: ByteArray): ByteArray?
}
