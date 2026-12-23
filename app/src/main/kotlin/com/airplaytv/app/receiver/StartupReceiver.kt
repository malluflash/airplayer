package com.airplaytv.app.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/** Starts the receiver with the TV, and again after an update of this app has stopped it. */
class StartupReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        Log.i("AirPlayControl", "starting in the background: ${intent.action}")
        KeepAvailableJob.startReceiver(context)
    }
}
