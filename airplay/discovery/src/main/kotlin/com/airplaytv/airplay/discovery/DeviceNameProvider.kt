package com.airplaytv.airplay.discovery

import android.content.Context
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

/**
 * The friendly name this receiver advertises (mDNS instance name, and what
 * appears in the sender's AirPlay picker). Defaults to the device's model
 * name and is persisted so a future settings screen (Phase 5) can rename it
 * without needing to touch the advertiser.
 */
class DeviceNameProvider @Inject constructor(@ApplicationContext context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun get(): String = prefs.getString(KEY_DEVICE_NAME, null) ?: defaultName()

    fun set(name: String) {
        prefs.edit().putString(KEY_DEVICE_NAME, name).apply()
    }

    private fun defaultName(): String = "${Build.MANUFACTURER} ${Build.MODEL}".trim()

    companion object {
        private const val PREFS_NAME = "airplay_identity"
        private const val KEY_DEVICE_NAME = "device_name"
    }
}
