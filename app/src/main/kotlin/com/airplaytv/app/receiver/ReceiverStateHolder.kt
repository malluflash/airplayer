package com.airplaytv.app.receiver

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** Single source of truth for what the receiver is currently doing, observed by the TV UI. */
@Singleton
class ReceiverStateHolder @Inject constructor() {

    private val _state = MutableStateFlow<ReceiverState>(ReceiverState.Idle)
    val state: StateFlow<ReceiverState> = _state.asStateFlow()

    fun update(state: ReceiverState) {
        _state.value = state
    }
}
