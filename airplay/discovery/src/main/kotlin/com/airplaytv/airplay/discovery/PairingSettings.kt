package com.airplaytv.airplay.discovery

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

/** Whether a new sender must enter a code shown on the TV. The codes themselves come from PinGate. */
class PairingSettings @Inject constructor(@ApplicationContext context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isPinRequired(): Boolean = prefs.getBoolean(KEY_PIN_REQUIRED, false)

    fun setPinRequired(required: Boolean) = prefs.edit().putBoolean(KEY_PIN_REQUIRED, required).apply()

    private companion object {
        const val PREFS_NAME = "airplay_identity"
        const val KEY_PIN_REQUIRED = "pin_required"
    }
}
