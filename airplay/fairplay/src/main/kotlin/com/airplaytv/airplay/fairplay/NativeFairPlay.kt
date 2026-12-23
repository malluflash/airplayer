package com.airplaytv.airplay.fairplay

import com.airplaytv.airplay.control.KeyExchange

/** [KeyExchange] backed by the bundled UxPlay/playfair code; see third_party/uxplay/NOTICE.md. */
class NativeFairPlay : KeyExchange {
    private var handle = create()

    @Synchronized override fun setup(request: ByteArray): ByteArray? = setup(handle, request)
    @Synchronized override fun handshake(request: ByteArray): ByteArray? = handshake(handle, request)
    @Synchronized override fun unwrap(wrappedKey: ByteArray): ByteArray? = decrypt(handle, wrappedKey)

    @Synchronized override fun close() {
        destroy(handle)
        handle = 0
    }

    private external fun create(): Long
    private external fun destroy(handle: Long)
    private external fun setup(handle: Long, request: ByteArray): ByteArray?
    private external fun handshake(handle: Long, request: ByteArray): ByteArray?
    private external fun decrypt(handle: Long, wrapped: ByteArray): ByteArray?

    private companion object {
        init { System.loadLibrary("airreceiver_fairplay") }
    }
}
