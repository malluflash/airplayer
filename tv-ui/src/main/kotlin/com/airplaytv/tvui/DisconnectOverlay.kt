package com.airplaytv.tvui

import androidx.compose.runtime.Composable

/** Confirmation shown over an active mirroring session on the first back-button press. */
@Composable
fun DisconnectOverlay(onConfirm: () -> Unit, onDismiss: () -> Unit) = ConfirmDialog(
    title = "Stop mirroring?",
    message = "Your device will disconnect from this TV.",
    stay = "Keep watching",
    confirm = "Stop mirroring",
    onConfirm = onConfirm,
    onDismiss = onDismiss,
)
