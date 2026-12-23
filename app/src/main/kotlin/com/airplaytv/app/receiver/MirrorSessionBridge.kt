package com.airplaytv.app.receiver

import com.airplaytv.airplay.discovery.DeviceNameProvider
import com.airplaytv.airplay.mirror.AvcConfig
import com.airplaytv.airplay.mirror.MirrorSessionListener
import com.airplaytv.mediapipeline.VideoDecoderPipeline
import javax.inject.Inject

/** Wires [com.airplaytv.airplay.mirror.MirrorStreamServer]'s callbacks into the video decoder and the receiver's observable state. */
class MirrorSessionBridge @Inject constructor(
    private val videoDecoderPipeline: VideoDecoderPipeline,
    private val receiverStateHolder: ReceiverStateHolder,
    private val deviceNameProvider: DeviceNameProvider,
) : MirrorSessionListener {

    override fun onSessionStart() {
        receiverStateHolder.update(ReceiverState.Mirroring(deviceNameProvider.get()))
    }

    override suspend fun onCodecConfig(config: AvcConfig, annexBCsd: ByteArray) {
        videoDecoderPipeline.start(annexBCsd)
    }

    override fun onVideoFrame(annexBPayload: ByteArray, presentationTimestamp: Long) {
        videoDecoderPipeline.feed(annexBPayload, presentationTimestamp)
    }

    override fun onSessionEnd() {
        videoDecoderPipeline.release()
        receiverStateHolder.update(ReceiverState.Advertising(deviceNameProvider.get()))
    }
}
