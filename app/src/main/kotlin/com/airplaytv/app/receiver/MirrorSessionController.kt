package com.airplaytv.app.receiver

import com.airplaytv.airplay.control.AirPlayControlServer
import javax.inject.Inject
import javax.inject.Singleton

/** Lets the TV UI (disconnect-on-back) reach the control server the [AirPlayReceiverService] owns. */
@Singleton
class MirrorSessionController @Inject constructor() {

    @Volatile
    private var server: AirPlayControlServer? = null

    fun attach(server: AirPlayControlServer) {
        this.server = server
    }

    fun detach() {
        server = null
    }

    fun disconnect() {
        server?.disconnectMirroring()
    }
}
