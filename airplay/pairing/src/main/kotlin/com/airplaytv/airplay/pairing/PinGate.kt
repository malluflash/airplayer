package com.airplaytv.airplay.pairing

import java.security.SecureRandom

/** The Ed25519 keys of senders that have entered a PIN here before. */
interface TrustedSenders {
    fun isTrusted(key: ByteArray): Boolean
    fun trust(key: ByteArray)
}

/**
 * Hands out the codes shown on the TV and limits guessing: a code allows few
 * tries and a short time, and many wrong tries in a row close the gate for a
 * while. Shared by all connections, so reconnecting gives nobody more tries.
 */
class PinGate(
    private val senders: TrustedSenders,
    /** Shows a code, or with null takes it away. */
    private val show: (String?) -> Unit,
    private val random: SecureRandom = SecureRandom(),
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private var code: String? = null
    private var expiresAt = 0L
    private var triesLeft = 0
    private var wrongInARow = 0
    private var closedUntil: Long? = null

    fun isTrusted(key: ByteArray): Boolean = senders.isTrusted(key)

    /** Shows a code, keeping a usable one so that asking again does not swap it mid-typing. False while closed. */
    @Synchronized
    fun open(): Boolean {
        if (isClosed()) return false
        if (current() == null || triesLeft <= 0 || expiresAt - nowMs() < LIFETIME_MS / 4) {
            code = "%04d".format(random.nextInt(10_000))
            expiresAt = nowMs() + LIFETIME_MS
            triesLeft = TRIES
        }
        show(code)
        return true
    }

    @Synchronized
    fun current(): String? {
        if (code != null && nowMs() >= expiresAt) cancel()
        return code
    }

    /** Uses up one try, counted as wrong until [accept]. False if [pin] may no longer be tried. */
    @Synchronized
    fun use(pin: String): Boolean {
        if (isClosed() || current() != pin || triesLeft <= 0) return false
        triesLeft--
        if (++wrongInARow >= MAX_WRONG) closedUntil = nowMs() + CLOSED_MS
        return true
    }

    @Synchronized
    fun wrong() {
        if (triesLeft <= 0 || isClosed()) cancel()
    }

    @Synchronized
    fun accept(key: ByteArray) {
        senders.trust(key)
        wrongInARow = 0
        closedUntil = null
        cancel()
    }

    @Synchronized
    fun cancel() {
        code = null
        show(null)
    }

    private fun isClosed(): Boolean {
        val until = closedUntil ?: return false
        if (nowMs() < until) return true
        closedUntil = null
        wrongInARow = 0
        return false
    }

    companion object {
        const val LIFETIME_MS = 120_000L
        const val TRIES = 3
        const val MAX_WRONG = 10
        const val CLOSED_MS = 600_000L
    }
}
