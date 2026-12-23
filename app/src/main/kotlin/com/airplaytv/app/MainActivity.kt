package com.airplaytv.app

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.airplaytv.airplay.discovery.Advertiser
import com.airplaytv.airplay.discovery.DeviceNameProvider
import com.airplaytv.airplay.discovery.PairingSettings
import com.airplaytv.airplay.discovery.StoredTrustedSenders
import com.airplaytv.app.receiver.AirPlayReceiverService
import com.airplaytv.app.receiver.Cover
import com.airplaytv.app.receiver.MirrorSessionController
import com.airplaytv.app.receiver.MusicHolder
import com.airplaytv.app.receiver.decode
import com.airplaytv.app.receiver.PinAccess
import com.airplaytv.app.receiver.ReceiverState
import com.airplaytv.app.receiver.ReceiverStateHolder
import com.airplaytv.app.receiver.ScreenOpener
import com.airplaytv.mediapipeline.MirrorSurfaceHost
import com.airplaytv.mediapipeline.StreamVideoPlayer
import com.airplaytv.tvui.AirPlayTvTheme
import com.airplaytv.tvui.DisconnectOverlay
import com.airplaytv.tvui.MirrorPlaybackScreen
import com.airplaytv.tvui.MusicScreen
import com.airplaytv.tvui.PinScreen
import com.airplaytv.tvui.SettingsScreen
import com.airplaytv.tvui.VideoScreen
import com.airplaytv.tvui.WaitingForConnectionScreen
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var receiverStateHolder: ReceiverStateHolder

    @Inject lateinit var mirrorSurfaceHost: MirrorSurfaceHost

    @Inject lateinit var videoPlayer: StreamVideoPlayer

    @Inject lateinit var mirrorSessionController: MirrorSessionController

    @Inject lateinit var deviceNameProvider: DeviceNameProvider

    @Inject lateinit var pairingSettings: PairingSettings

    @Inject lateinit var advertiser: Advertiser

    @Inject lateinit var screenOpener: ScreenOpener

    @Inject lateinit var pinAccess: PinAccess

    @Inject lateinit var musicHolder: MusicHolder

    @Inject lateinit var trustedSenders: StoredTrustedSenders

    private var online by mutableStateOf(true)
    private var pinRequired by mutableStateOf(false)
    private var mayOpenByItself by mutableStateOf(true)
    private var leaving: Job? = null

    private val connectivity by lazy { getSystemService(ConnectivityManager::class.java) }
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { online = true }
        override fun onLost(network: Network) { online = false }
    }

    private val requestNotificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* notification is best-effort */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        requestNotificationPermissionIfNeeded()
        ContextCompat.startForegroundService(this, Intent(this, AirPlayReceiverService::class.java))

        setContent {
            val state by receiverStateHolder.state.collectAsState()
            val video by videoPlayer.screen.collectAsState()
            val code by pinAccess.code.collectAsState()
            val song by musicHolder.now.collectAsState()
            val cover by produceState<Cover?>(null, song?.artwork) {
                value = song?.artwork?.let { withContext(Dispatchers.Default) { it.decode() } }
            }
            var remembered by remember { mutableStateOf(0) }
            var showSettings by remember { mutableStateOf(false) }
            var showDisconnectConfirm by remember { mutableStateOf(false) }

            AirPlayTvTheme {
                when {
                    state is ReceiverState.Mirroring -> {
                        BackHandler { showDisconnectConfirm = !showDisconnectConfirm }
                        val aspectRatio by mirrorSurfaceHost.aspectRatio.collectAsState()
                        MirrorPlaybackScreen(
                            aspectRatio = aspectRatio,
                            onSurfaceAvailable = mirrorSurfaceHost::provide,
                            onSurfaceDestroyed = { mirrorSurfaceHost.provide(null) },
                        )
                        if (showDisconnectConfirm) {
                            DisconnectOverlay(
                                onConfirm = {
                                    showDisconnectConfirm = false
                                    mirrorSessionController.disconnect()
                                },
                                onDismiss = { showDisconnectConfirm = false },
                            )
                        }
                    }
                    // Not kept underneath: the remote must only reach what is on top.
                    video != null || code != null -> Unit
                    song != null -> song?.let {
                        MusicScreen(
                            it.title, it.artist, it.album,
                            cover?.picture?.asImageBitmap(), cover?.backdrop?.asImageBitmap(),
                            it.positionSeconds, it.durationSeconds, it.playing,
                            onStop = mirrorSessionController::disconnect,
                        )
                    }
                    showSettings -> {
                        BackHandler { showSettings = false }
                        SettingsScreen(
                            deviceName = state.displayName(),
                            pinRequired = pinRequired,
                            rememberedDevices = remembered,
                            version = remember { packageManager.getPackageInfo(packageName, 0).versionName.orEmpty() },
                            onRename = { showRenameDialog(deviceNameProvider.get()) { applySettings(it, pinRequired) } },
                            onPinRequiredChange = { applySettings(deviceNameProvider.get(), it) },
                            onForgetDevices = { trustedSenders.forgetAll(); remembered = 0 },
                            opensByItself = mayOpenByItself,
                            onAllowOpening = ::askToOpenByItself,
                            onLicences = ::showLicences,
                        )
                    }
                    else -> {
                        WaitingForConnectionScreen(
                            deviceName = state.displayName(),
                            online = online,
                            pinRequired = pinRequired,
                            onSettingsClick = {
                                remembered = trustedSenders.count
                                showSettings = true
                            },
                            onAllowOpening = if (mayOpenByItself) null else ::askToOpenByItself,
                        )
                    }
                }
                // On top of, not instead of, any mirroring: that must keep its surface.
                video?.let {
                    BackHandler { videoPlayer.closeFromTv() }
                    VideoScreen(it, videoPlayer::setSurface, videoPlayer::togglePause, videoPlayer::skip, videoPlayer::choose)
                }
                code?.let {
                    BackHandler { pinAccess.gate.cancel() }
                    PinScreen(it, onCancel = pinAccess.gate::cancel)
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        leaving?.cancel()
        screenOpener.visible = true
        online = connectivity.activeNetwork != null
        connectivity.registerDefaultNetworkCallback(networkCallback, Handler(Looper.getMainLooper()))
    }

    override fun onResume() {
        super.onResume()
        mayOpenByItself = screenOpener.isAllowed()
        pinRequired = pairingSettings.isPinRequired()
    }

    /** Leaving ends whatever is showing. The pause ignores the brief stop that waking the screen can cause. */
    override fun onStop() {
        super.onStop()
        screenOpener.visible = false
        connectivity.unregisterNetworkCallback(networkCallback)
        if (isChangingConfigurations) return
        leaving = lifecycleScope.launch {
            delay(LEAVING_MS)
            endSessions()
        }
    }

    override fun onDestroy() {
        if (isFinishing) endSessions()
        super.onDestroy()
    }

    private fun endSessions() {
        if (videoPlayer.screen.value != null) videoPlayer.closeFromTv()
        if (receiverStateHolder.state.value is ReceiverState.Mirroring) mirrorSessionController.disconnect()
    }

    private fun askToOpenByItself() {
        val request = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
        runCatching { startActivity(request) }.onFailure { Log.w("AirPlayControl", "this TV has no such setting", it) }
    }

    private fun showRenameDialog(currentName: String, onRenamed: (String) -> Unit) {
        val input = EditText(this).apply { setText(currentName); setSelection(text.length); isSingleLine = true }
        val inset = (20 * resources.displayMetrics.density).toInt() // lines the field up with the title
        val field = FrameLayout(this).apply { setPadding(inset, 0, inset, 0); addView(input) }
        AlertDialog.Builder(this, R.style.Dialog_AirPlayTv)
            .setTitle(R.string.settings_device_name_label)
            .setView(field)
            .setPositiveButton(R.string.settings_save) { _, _ ->
                val newName = input.text.toString().trim()
                if (newName.isNotEmpty()) onRenamed(newName)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showLicences() {
        val inset = (24 * resources.displayMetrics.density).toInt()
        val text = TextView(this).apply {
            text = assets.open("licences.txt").bufferedReader().use { it.readText() }
            setPadding(inset, inset / 2, inset, inset / 2)
        }
        // Focusable, so that the remote's up and down scroll it.
        val scroll = ScrollView(this).apply { isFocusable = true; addView(text) }
        AlertDialog.Builder(this, R.style.Dialog_AirPlayTv)
            .setTitle(R.string.licences_title)
            .setView(scroll)
            .setPositiveButton(android.R.string.ok, null)
            .show()
        scroll.requestFocus()
    }

    private fun applySettings(deviceName: String, pinRequired: Boolean) {
        val trimmedName = deviceName.trim().ifEmpty { deviceNameProvider.get() }
        deviceNameProvider.set(trimmedName)
        pairingSettings.setPinRequired(pinRequired)
        advertiser.stop()
        advertiser.start(trimmedName, pinRequired)
        receiverStateHolder.update(
            ReceiverState.Advertising(trimmedName),
        )
        this.pinRequired = pinRequired
        if (!pinRequired) pinAccess.gate.cancel()
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) {
            requestNotificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun ReceiverState.displayName(): String = when (this) {
        is ReceiverState.Advertising -> deviceName
        is ReceiverState.Mirroring -> deviceName
        ReceiverState.Idle -> "${Build.MANUFACTURER} ${Build.MODEL}".trim()
    }

    private companion object {
        const val LEAVING_MS = 1_500L
    }
}
