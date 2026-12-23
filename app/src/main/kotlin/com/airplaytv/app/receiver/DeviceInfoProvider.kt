package com.airplaytv.app.receiver

import com.airplaytv.airplay.discovery.AirPlayTxtRecordBuilder
import com.airplaytv.airplay.discovery.DeviceNameProvider
import com.airplaytv.airplay.discovery.PairingSettings
import com.airplaytv.airplay.discovery.ReceiverIdentity
import com.airplaytv.airplay.discovery.featureBitsAsLong
import com.airplaytv.core.plist.PlistCodec
import com.airplaytv.mediapipeline.panelSize
import java.util.UUID
import javax.inject.Inject

/** Builds the `GET /info` body. It must agree with the mDNS records, so both come from the same builder. */
class DeviceInfoProvider @Inject constructor(
    private val identity: ReceiverIdentity,
    private val names: DeviceNameProvider,
    private val pairing: PairingSettings,
) {
    private val txt = AirPlayTxtRecordBuilder(identity)

    /** Stable, but distinct from the receiver's own `pi`. */
    private val displayId = UUID.nameUUIDFromBytes("display:${identity.pairingId}".toByteArray()).toString()

    /** Senders may choose the quality of videos, and of mirroring, by this. Use FULL_HD alone if mirroring suffers. */
    private val panel = panelSize()?.takeIf { it.first >= FULL_HD.first } ?: FULL_HD

    fun build(): ByteArray {
        val (width, height) = panel
        val name = names.get()
        val pin = pairing.isPinRequired()
        return PlistCodec.encodeBinary(
            mapOf(
                "txtAirPlay" to txt.airplayTxtBytes(name, pin),
                "name" to name,
                "deviceID" to identity.deviceId,
                "macAddress" to identity.deviceId,
                "features" to featureBitsAsLong(),
                "statusFlags" to AirPlayTxtRecordBuilder.STATUS_FLAGS,
                "model" to MODEL,
                "sourceVersion" to PROTOCOL_VERSION,
                "vv" to 2,
                "keepAliveLowPower" to true,
                "keepAliveSendStatsAsBody" to true,
                "pk" to identity.keyPair.publicKey,
                "pi" to identity.pairingId.toString(),
                "initialVolume" to 0.0,
                "audioFormats" to listOf(100, 101).map {
                    mapOf("type" to it, "audioInputFormats" to ALL_FORMATS, "audioOutputFormats" to ALL_FORMATS)
                },
                "audioLatencies" to listOf(100, 101).map {
                    mapOf("type" to it, "audioType" to "default", "inputLatencyMicros" to 0, "outputLatencyMicros" to 0)
                },
                "displays" to listOf(
                    mapOf(
                        "uuid" to displayId,
                        "width" to width, "height" to height,
                        "widthPixels" to width, "heightPixels" to height,
                        "widthPhysical" to 0, "heightPhysical" to 0,
                        "refreshRate" to 1.0 / 60.0, "maxFPS" to 60,
                        "rotation" to false, "overscanned" to false,
                        "features" to 14,
                    ),
                ),
            ),
        )
    }

    private companion object {
        const val MODEL = "AppleTV3,2"
        const val PROTOCOL_VERSION = "220.68"
        const val ALL_FORMATS = 0x3FFFFFC
        val FULL_HD = 1920 to 1080
    }
}
