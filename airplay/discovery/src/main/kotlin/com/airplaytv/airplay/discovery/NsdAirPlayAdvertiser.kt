package com.airplaytv.airplay.discovery

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Advertises `_airplay._tcp` and `_raop._tcp` via [NsdManager]. Registration
 * on Android is known to be flaky on some OEM TV firmware if the device
 * isn't holding a Wi-Fi multicast lock, so this acquires one for the
 * lifetime of the advertisement.
 */
@Singleton
class NsdAirPlayAdvertiser @Inject constructor(
    @param:ApplicationContext private val appContext: Context,
    identity: ReceiverIdentity,
) : Advertiser {

    private val nsdManager = appContext.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val txtRecordBuilder = AirPlayTxtRecordBuilder(identity)

    private var multicastLock: WifiManager.MulticastLock? = null
    private var airplayListener: NsdManager.RegistrationListener? = null
    private var raopListener: NsdManager.RegistrationListener? = null

    override fun start(deviceName: String, pinRequired: Boolean) {
        acquireMulticastLock()
        registerAirplayService(deviceName, pinRequired)
        registerRaopService(deviceName, pinRequired)
    }

    override fun stop() {
        airplayListener?.let { runCatching { nsdManager.unregisterService(it) } }
        raopListener?.let { runCatching { nsdManager.unregisterService(it) } }
        airplayListener = null
        raopListener = null
        releaseMulticastLock()
    }

    private fun acquireMulticastLock() {
        if (multicastLock != null) return
        val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        multicastLock = wifiManager?.createMulticastLock(MULTICAST_LOCK_TAG)?.apply {
            setReferenceCounted(true)
            acquire()
        }
    }

    private fun releaseMulticastLock() {
        multicastLock?.let { if (it.isHeld) it.release() }
        multicastLock = null
    }

    private fun registerAirplayService(deviceName: String, pinRequired: Boolean) {
        val info = NsdServiceInfo().apply {
            serviceName = deviceName
            serviceType = SERVICE_TYPE_AIRPLAY
            port = AirPlayPorts.AIRPLAY
            for ((key, value) in txtRecordBuilder.airplayTxtRecord(deviceName, pinRequired)) {
                setAttribute(key, value)
            }
        }
        val listener = loggingListener("_airplay._tcp")
        airplayListener = listener
        nsdManager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
    }

    private fun registerRaopService(deviceName: String, pinRequired: Boolean) {
        val info = NsdServiceInfo().apply {
            serviceName = txtRecordBuilder.raopInstanceName(deviceName)
            serviceType = SERVICE_TYPE_RAOP
            port = AirPlayPorts.AIRPLAY // bit 30: audio shares the control port
            for ((key, value) in txtRecordBuilder.raopTxtRecord(pinRequired)) {
                setAttribute(key, value)
            }
        }
        val listener = loggingListener("_raop._tcp")
        raopListener = listener
        nsdManager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
    }

    private fun loggingListener(label: String) = object : NsdManager.RegistrationListener {
        override fun onServiceRegistered(info: NsdServiceInfo) {
            Log.i(TAG, "$label registered")
        }

        override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) {
            Log.e(TAG, "$label registration failed: errorCode=$errorCode")
        }

        override fun onServiceUnregistered(info: NsdServiceInfo) {
            Log.i(TAG, "$label unregistered")
        }

        override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) {
            Log.e(TAG, "$label unregistration failed: errorCode=$errorCode")
        }
    }

    private companion object {
        const val TAG = "AirPlayAdvertiser"
        const val MULTICAST_LOCK_TAG = "airplay-mdns"
        const val SERVICE_TYPE_AIRPLAY = "_airplay._tcp"
        const val SERVICE_TYPE_RAOP = "_raop._tcp"
    }
}
