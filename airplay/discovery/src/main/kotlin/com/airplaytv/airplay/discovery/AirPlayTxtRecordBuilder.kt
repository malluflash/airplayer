package com.airplaytv.airplay.discovery

/**
 * Builds the mDNS TXT record fields for the `_airplay._tcp` and `_raop._tcp`
 * services, following the field names and example values documented at
 * https://openairplay.github.io/airplay-spec/service_discovery.html.
 *
 * `model` intentionally uses an "AppleTV"-prefixed value: the spec documents
 * that senders classify a receiver's subtype (and therefore which UI/features
 * they offer) by checking whether `deviceModel` has that prefix. This is a
 * protocol negotiation parameter read by the sender's OS, not a claim shown
 * to a person, and matches the identification scheme every third-party
 * AirPlay receiver relies on to be treated as mirroring-capable.
 */
class AirPlayTxtRecordBuilder(
    private val identity: ReceiverIdentity,
) {

    fun airplayTxtRecord(
        deviceName: String,
        pinRequired: Boolean,
        featureBits: Set<Int> = AirPlayFeatureBits.DEFAULT_PROFILE,
    ): Map<String, String> = mapOf(
        "deviceid" to identity.deviceId,
        "features" to encodeFeatureBits(featureBits),
        "flags" to if (pinRequired) "0x4" else "0x%X".format(STATUS_FLAGS),
        "model" to MODEL,
        "srcvers" to PROTOCOL_VERSION,
        "vv" to "2",
        "pw" to pinRequired.toString(),
        "pi" to identity.pairingId.toString(),
        "pk" to publicKeyHex,
    )

    fun raopTxtRecord(pinRequired: Boolean): Map<String, String> = mapOf(
        "txtvers" to "1",
        "ch" to "2",
        "cn" to "0,1,2,3",
        "da" to "true",
        "et" to "0,3,5",
        "ft" to encodeFeatureBits(AirPlayFeatureBits.DEFAULT_PROFILE),
        "sf" to if (pinRequired) "0x8C" else "0x%X".format(STATUS_FLAGS),
        "vv" to "2",
        "vn" to "65537",
        "pk" to publicKeyHex,
        "md" to "0,1,2",
        "pw" to pinRequired.toString(),
        "sr" to "44100",
        "ss" to "16",
        "sv" to "false",
        "tp" to "UDP",
        "vs" to PROTOCOL_VERSION,
        "am" to MODEL,
    )

    fun raopInstanceName(deviceName: String): String = identity.deviceId.asRaopInstanceName(deviceName)

    private val publicKeyHex: String
        get() = identity.keyPair.publicKey.joinToString("") { "%02x".format(it) }

    /** DNS TXT wire format (length-prefixed "key=value"), returned as `txtAirPlay` from `GET /info`. */
    fun airplayTxtBytes(deviceName: String, pinRequired: Boolean): ByteArray =
        airplayTxtRecord(deviceName, pinRequired).entries.fold(ByteArray(0)) { all, (key, value) ->
            val entry = "$key=$value".toByteArray(Charsets.UTF_8)
            all + entry.size.toByte() + entry
        }

    companion object {
        private const val MODEL = "AppleTV3,2"
        private const val PROTOCOL_VERSION = "220.68"

        /**
         * Audio cable attached (bit 2), and bit 6, which receivers known to work with iOS set. `/info`
         * reports this with or without a PIN; the PIN values in the records above follow those receivers too.
         */
        const val STATUS_FLAGS = 0x44
    }
}
