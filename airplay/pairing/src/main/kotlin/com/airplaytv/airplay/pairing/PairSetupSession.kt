package com.airplaytv.airplay.pairing

import com.airplaytv.core.crypto.Srp6aServer
import com.airplaytv.core.crypto.SrpAuthenticationException
import java.math.BigInteger

sealed interface PairSetupResult {
    data class Continue(val responseTlv: ByteArray) : PairSetupResult
    data class Complete(val responseTlv: ByteArray, val sharedSecret: ByteArray) : PairSetupResult
    data class Failed(val responseTlv: ByteArray) : PairSetupResult
}

/**
 * HAP transient pair-setup (M1-M4): SRP-6a authenticates the sender against
 * the fixed PIN "3939", and the resulting SRP session key becomes the
 * control-channel encryption key directly -- no Ed25519 identity exchange or
 * pair-verify step, matching the "Transient Pairing" flow at
 * https://openairplay.github.io/airplay-spec/pairing/hkp.html, which is what
 * this receiver's advertised SupportsTransientPairing feature bit promises.
 */
class PairSetupSession(private val pin: String = DEFAULT_PIN) {

    private var srpServer: Srp6aServer? = null

    /** Processes one pair-setup TLV8 request body and returns the outcome, including the TLV8 response body to send back. */
    fun handle(requestTlv: ByteArray): PairSetupResult {
        val request = Tlv8Codec.decode(requestTlv)
        val state = request[TYPE_STATE]?.firstOrNull()?.toInt() ?: return PairSetupResult.Failed(errorResponse(2, ERROR_UNKNOWN))
        return when (state) {
            1 -> handleM1()
            3 -> handleM3(request)
            else -> PairSetupResult.Failed(errorResponse(state + 1, ERROR_UNKNOWN))
        }
    }

    private fun handleM1(): PairSetupResult {
        val server = Srp6aServer(USERNAME, pin)
        srpServer = server
        val response = Tlv8Codec.encode(
            listOf(
                TYPE_STATE to byteArrayOf(2),
                TYPE_PUBLIC_KEY to Srp6aServer.unsignedBytes(server.publicB, Srp6aServer.N_BYTE_LENGTH),
                TYPE_SALT to server.salt,
            ),
        )
        return PairSetupResult.Continue(response)
    }

    private fun handleM3(request: Map<Int, ByteArray>): PairSetupResult {
        val server = srpServer ?: return PairSetupResult.Failed(errorResponse(4, ERROR_UNKNOWN))
        val clientPublicKeyBytes = request[TYPE_PUBLIC_KEY] ?: return PairSetupResult.Failed(errorResponse(4, ERROR_UNKNOWN))
        val clientProof = request[TYPE_PROOF] ?: return PairSetupResult.Failed(errorResponse(4, ERROR_UNKNOWN))
        val clientPublicA = BigInteger(1, clientPublicKeyBytes)

        return try {
            val result = server.verify(clientPublicA, clientProof)
            val response = Tlv8Codec.encode(
                listOf(
                    TYPE_STATE to byteArrayOf(4),
                    TYPE_PROOF to result.serverProof,
                ),
            )
            PairSetupResult.Complete(response, result.sessionKey)
        } catch (e: SrpAuthenticationException) {
            PairSetupResult.Failed(errorResponse(4, ERROR_AUTHENTICATION))
        }
    }

    private fun errorResponse(state: Int, error: Int): ByteArray = Tlv8Codec.encode(
        listOf(TYPE_STATE to byteArrayOf(state.toByte()), TYPE_ERROR to byteArrayOf(error.toByte())),
    )

    companion object {
        const val DEFAULT_PIN = "3939"
        private const val USERNAME = "Pair-Setup"

        private const val TYPE_SALT = 0x02
        private const val TYPE_PUBLIC_KEY = 0x03
        private const val TYPE_PROOF = 0x04
        private const val TYPE_STATE = 0x06
        private const val TYPE_ERROR = 0x07

        private const val ERROR_UNKNOWN = 0x01
        private const val ERROR_AUTHENTICATION = 0x02
    }
}
