package com.airplaytv.app.receiver

import com.airplaytv.airplay.control.MusicListener
import com.airplaytv.airplay.control.NowPlaying
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** The song being played as sound only, for the TV screen; null when there is none. */
@Singleton
class MusicHolder @Inject constructor() : MusicListener {
    private val _now = MutableStateFlow<NowPlaying?>(null)
    val now: StateFlow<NowPlaying?> = _now.asStateFlow()

    override fun onMusic(now: NowPlaying?) { _now.value = now }
}
