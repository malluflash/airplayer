package com.airplaytv.app.receiver

sealed interface ReceiverState {
    data object Idle : ReceiverState
    data class Advertising(val deviceName: String) : ReceiverState
    data class Mirroring(val deviceName: String) : ReceiverState
}
