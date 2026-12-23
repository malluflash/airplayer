package com.airplaytv.app.receiver

import com.airplaytv.airplay.discovery.StoredTrustedSenders
import com.airplaytv.airplay.pairing.PinGate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/** Links the server that asks for a PIN with the screen that shows it. */
@Singleton
class PinAccess @Inject constructor(senders: StoredTrustedSenders) {
    private val _code = MutableStateFlow<String?>(null)

    /** The code to show now, or null. */
    val code: StateFlow<String?> = _code.asStateFlow()

    val gate = PinGate(senders, show = { _code.value = it })

    init {
        CoroutineScope(Dispatchers.Default + SupervisorJob()).launch {
            code.collectLatest { shown ->
                while (shown != null) { // asking the gate also takes an expired code off the screen
                    delay(1_000)
                    gate.current()
                }
            }
        }
    }
}
