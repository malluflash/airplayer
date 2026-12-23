package com.airplaytv.airplay.discovery

import android.content.Context
import com.airplaytv.airplay.pairing.TrustedSenders
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Remembers which senders have entered a PIN, by their public key. */
@Singleton
class StoredTrustedSenders @Inject constructor(@ApplicationContext context: Context) : TrustedSenders {
    private val prefs = context.getSharedPreferences("trusted_senders", Context.MODE_PRIVATE)

    val count: Int get() = prefs.all.size

    override fun isTrusted(key: ByteArray): Boolean = prefs.contains(hex(key))
    override fun trust(key: ByteArray) = prefs.edit().putLong(hex(key), System.currentTimeMillis()).apply()
    fun forgetAll() = prefs.edit().clear().apply()

    private fun hex(key: ByteArray) = key.joinToString("") { "%02x".format(it) }
}
