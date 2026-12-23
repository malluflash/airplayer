package com.airplaytv.app.receiver

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import com.airplaytv.app.MainActivity
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Brings the app onto the TV when there is something to show. */
@Singleton
class ScreenOpener @Inject constructor(@param:ApplicationContext private val context: Context) {

    /** Kept up to date by the activity. */
    @Volatile var visible = false

    /** Android lets an app open itself from the background only if the user has allowed it to display over others. */
    fun isAllowed(): Boolean = Settings.canDrawOverlays(context)

    fun open() {
        wakeScreen()
        if (visible) return
        if (!isAllowed()) Log.w("AirPlayControl", "not allowed to open by itself; the picture needs the app to be open")
        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Also ends the screensaver, which would otherwise stay on top. The screen views keep it on from there. */
    @SuppressLint("WakelockTimeout")
    @Suppress("DEPRECATION")
    private fun wakeScreen() {
        val power = context.getSystemService(PowerManager::class.java)
        power.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "AirPlayer:open")
            .acquire(WAKE_MS)
    }

    private companion object {
        const val WAKE_MS = 10_000L
    }
}
