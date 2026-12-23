package com.airplaytv.airplay.discovery

import android.content.Context
import android.util.Base64
import dagger.hilt.android.qualifiers.ApplicationContext
import com.airplaytv.airplay.pairing.ReceiverKeyPair
import java.security.SecureRandom
import java.util.UUID
import javax.inject.Inject

/**
 * A stable, locally-generated identity for this receiver: a MAC-address-shaped
 * `deviceid` and a pairing UUID (`pi`), both required by the mDNS TXT records
 * and later by the pairing handshake. Android has not exposed the real Wi-Fi
 * MAC address to apps since API 23, so this is a randomly generated value
 * persisted on first run, not a real hardware address.
 */
class ReceiverIdentity @Inject constructor(@ApplicationContext context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** MAC-address-formatted device identifier, e.g. "A2:3F:9C:11:6B:04". */
    val deviceId: String by lazy {
        prefs.getString(KEY_DEVICE_ID, null) ?: generateDeviceId().also {
            prefs.edit().putString(KEY_DEVICE_ID, it).apply()
        }
    }

    /** Pairing identifier (`pi`) advertised alongside the device's public key. */
    val pairingId: UUID by lazy {
        prefs.getString(KEY_PAIRING_ID, null)?.let(UUID::fromString) ?: UUID.randomUUID().also {
            prefs.edit().putString(KEY_PAIRING_ID, it.toString()).apply()
        }
    }

    /** Long-term signing identity; must survive restarts so senders recognise this receiver. */
    val keyPair: ReceiverKeyPair by lazy {
        prefs.getString(KEY_SEED, null)
            ?.let { ReceiverKeyPair(Base64.decode(it, Base64.NO_WRAP)) }
            ?: ReceiverKeyPair.generate().also {
                prefs.edit().putString(KEY_SEED, Base64.encodeToString(it.seed, Base64.NO_WRAP)).apply()
            }
    }

    private fun generateDeviceId(): String {
        val bytes = ByteArray(6).also(SecureRandom()::nextBytes)
        // Set the locally-administered bit and clear the multicast bit so this
        // reads as a locally-assigned, unicast address, matching real MAC shape.
        bytes[0] = ((bytes[0].toInt() or 0x02) and 0xFE).toByte()
        return bytes.joinToString(":") { "%02X".format(it) }
    }

    companion object {
        private const val PREFS_NAME = "airplay_identity"
        private const val KEY_SEED = "signing_seed"
        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_PAIRING_ID = "pairing_id"
    }
}

/** Formats "AA:BB:CC:DD:EE:FF" + "Living Room" as "AABBCCDDEEFF@Living Room", per the RAOP instance-name convention. */
internal fun String.asRaopInstanceName(receiverName: String): String =
    "${replace(":", "")}@$receiverName"
