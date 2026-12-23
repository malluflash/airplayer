package com.airplaytv.app.receiver

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import com.airplaytv.airplay.audio.AudioFrameSink
import com.airplaytv.airplay.control.AirPlayControlServer
import com.airplaytv.airplay.control.VideoHandover
import com.airplaytv.airplay.discovery.Advertiser
import com.airplaytv.airplay.discovery.AirPlayPorts
import com.airplaytv.airplay.discovery.DeviceNameProvider
import com.airplaytv.airplay.discovery.PairingSettings
import com.airplaytv.airplay.discovery.ReceiverIdentity
import com.airplaytv.airplay.fairplay.NativeFairPlay
import com.airplaytv.app.MainActivity
import com.airplaytv.app.R
import com.airplaytv.mediapipeline.StreamVideoPlayer
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Foreground service that keeps this receiver discoverable and reachable:
 * owns the mDNS advertisement and the control server, so both survive the
 * launcher Activity being backgrounded or destroyed.
 */
@AndroidEntryPoint
class AirPlayReceiverService : Service() {

    @Inject lateinit var advertiser: Advertiser

    @Inject lateinit var deviceNameProvider: DeviceNameProvider

    @Inject lateinit var receiverIdentity: ReceiverIdentity

    @Inject lateinit var pairingSettings: PairingSettings

    @Inject lateinit var receiverStateHolder: ReceiverStateHolder

    @Inject lateinit var audioFrameSink: AudioFrameSink

    @Inject lateinit var videoPlayer: StreamVideoPlayer

    @Inject lateinit var deviceInfoProvider: DeviceInfoProvider

    @Inject lateinit var mirrorSessionBridge: MirrorSessionBridge

    @Inject lateinit var mirrorSessionController: MirrorSessionController

    @Inject lateinit var screenOpener: ScreenOpener

    @Inject lateinit var pinAccess: PinAccess

    @Inject lateinit var musicHolder: MusicHolder

    private val wifiLocks = mutableListOf<WifiManager.WifiLock>()
    private val connectivity by lazy { getSystemService(ConnectivityManager::class.java) }
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var airPlayControlServer: AirPlayControlServer? = null
    private val serviceScope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        val deviceName = deviceNameProvider.get()
        val pinRequired = pairingSettings.isPinRequired()
        startInForeground(ReceiverState.Advertising(deviceName))
        advertiser.start(deviceName, pinRequired)
        keepWifiResponsive()
        airPlayControlServer = AirPlayControlServer(
            AirPlayPorts.AIRPLAY,
            deviceInfoProvider = { deviceInfoProvider.build() },
            identity = receiverIdentity.keyPair,
            keyExchange = { NativeFairPlay() },
            mirrorListener = mirrorSessionBridge,
            audioSink = object : AudioFrameSink by audioFrameSink {
                override fun onVolume(decibels: Float) {
                    audioFrameSink.onVolume(decibels)
                    videoPlayer.setSenderVolume(decibels)
                }
            },
            video = VideoHandover(videoPlayer, receiverIdentity.deviceId) { Log.i("AirPlayControl", it) },
            onExchange = { Log.i("AirPlayControl", it) },
            pinRequired = { pairingSettings.isPinRequired() },
            pinGate = pinAccess.gate,
            musicListener = musicHolder,
        ).also {
            it.start()
            mirrorSessionController.attach(it)
        }
        receiverStateHolder.update(
            ReceiverState.Advertising(deviceName),
        )
        observeStateForNotification()
        openWhenThereIsSomethingToShow()
        announceAgainOnNewNetwork()
        KeepAvailableJob.schedule(this)
    }

    /** Every start must be answered with startForeground, even when already running, or Android kills the app. */
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startInForeground(receiverStateHolder.state.value)
        return START_STICKY
    }

    override fun onDestroy() {
        serviceScope.cancel()
        networkCallback?.let { connectivity.unregisterNetworkCallback(it) }
        networkCallback = null
        wifiLocks.forEach { it.release() }
        wifiLocks.clear()
        airPlayControlServer?.stop()
        airPlayControlServer = null
        videoPlayer.stop()
        mirrorSessionController.detach()
        advertiser.stop()
        receiverStateHolder.update(ReceiverState.Idle)
        super.onDestroy()
        // Nothing in this app stops the service, so the system did, for instance just after restarting it.
        Log.w("AirPlayControl", "stopped by the system, starting again")
        val app = applicationContext
        KeepAvailableJob.scheduleSoon(app) // for when the process is closed before the quicker way below
        Handler(Looper.getMainLooper()).postDelayed({ KeepAvailableJob.startReceiver(app) }, RESTART_MS)
    }

    /** Wi-Fi power saving holds packets back in bursts, which is heard as gaps in the sound. */
    @Suppress("DEPRECATION")
    private fun keepWifiResponsive() {
        val wifi = applicationContext.getSystemService(WifiManager::class.java) ?: return
        val modes = mutableListOf(WifiManager.WIFI_MODE_FULL_HIGH_PERF)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) modes += WifiManager.WIFI_MODE_FULL_LOW_LATENCY
        for (mode in modes) {
            runCatching { wifiLocks += wifi.createWifiLock(mode, "AirPlayer:$mode").apply { setReferenceCounted(false); acquire() } }
                .onFailure { Log.w("AirPlayControl", "Wi-Fi lock $mode unavailable", it) }
        }
    }

    /** Once per kind, so that leaving a song's screen does not bring it back with the next song. */
    private fun openWhenThereIsSomethingToShow() {
        val reasons = listOf(
            receiverStateHolder.state.map { it is ReceiverState.Mirroring },
            videoPlayer.screen.map { it != null },
            pinAccess.code.map { it != null },
            musicHolder.now.map { it != null },
        )
        for (reason in reasons) {
            serviceScope.launch(Dispatchers.Main) { reason.distinctUntilChanged().filter { it }.collect { screenOpener.open() } }
        }
    }

    /** At start-up and after standby the network may arrive later than this app. */
    private fun announceAgainOnNewNetwork() {
        val callback = object : ConnectivityManager.NetworkCallback() {
            private var announcedOn: Network? = connectivity.activeNetwork

            override fun onAvailable(network: Network) {
                if (network == announcedOn) return
                announcedOn = network
                Log.i("AirPlayControl", "network available, announcing again")
                advertiser.stop()
                advertiser.start(deviceNameProvider.get(), pairingSettings.isPinRequired())
            }

            override fun onLost(network: Network) { announcedOn = null }
        }
        connectivity.registerDefaultNetworkCallback(callback, Handler(Looper.getMainLooper()))
        networkCallback = callback
    }

    private fun observeStateForNotification() {
        serviceScope.launch {
            receiverStateHolder.state.collect { state ->
                // A failure updating the notification is not worth taking the
                // whole receiver service (mDNS, RAOP, mirroring) down for.
                runCatching {
                    val manager = getSystemService(NotificationManager::class.java)
                    manager.notify(NOTIFICATION_ID, buildNotification(state))
                }
            }
        }
    }

    private fun startInForeground(state: ReceiverState) {
        val notification = buildNotification(state)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(state: ReceiverState): Notification {
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val text = when (state) {
            is ReceiverState.Mirroring -> getString(R.string.notification_mirroring, state.deviceName)
            is ReceiverState.Advertising -> getString(R.string.notification_ready, state.deviceName)
            ReceiverState.Idle -> getString(R.string.notification_ready, deviceNameProvider.get())
        }
        return NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .build()
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            NOTIFICATION_CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        )
        manager.createNotificationChannel(channel)
    }

    private companion object {
        const val NOTIFICATION_CHANNEL_ID = "airplay_receiver"
        const val NOTIFICATION_ID = 1
        const val RESTART_MS = 1_000L
    }
}
