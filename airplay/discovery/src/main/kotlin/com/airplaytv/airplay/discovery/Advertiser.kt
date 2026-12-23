package com.airplaytv.airplay.discovery

/** Advertises this receiver's AirPlay services over the local network. */
interface Advertiser {
    fun start(deviceName: String, pinRequired: Boolean = false)
    fun stop()
}

/** Fixed ports this receiver advertises and, from Phase 2 onward, binds real servers to. */
object AirPlayPorts {
    const val AIRPLAY = 7000
    const val RAOP = 5000
    /** Screen mirroring's HTTP server. Historically a fixed, non-advertised port real senders assume. */
    const val MIRROR = 7100
}
