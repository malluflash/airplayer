package com.airplaytv.tvui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import java.util.Calendar

/**
 * Every change takes effect at once. Renaming opens a native dialog (see
 * [onRename]) rather than an inline Compose text field, which would trap the
 * D-pad: up and down become cursor movement before focus can move.
 */
@Composable
fun SettingsScreen(
    deviceName: String,
    pinRequired: Boolean,
    rememberedDevices: Int,
    version: String,
    onRename: () -> Unit,
    onPinRequiredChange: (Boolean) -> Unit,
    onForgetDevices: () -> Unit,
    opensByItself: Boolean = true,
    onAllowOpening: () -> Unit = {},
    onLicences: () -> Unit = {},
) {
    var confirmForget by remember { mutableStateOf(false) }
    SkyBackground(skyAt(rememberNow().get(Calendar.HOUR_OF_DAY)), lightAt = Offset(0.1f, 1f)) {
        Row(Modifier.fillMaxSize().padding(horizontal = 56.dp, vertical = 44.dp)) {
            Column(Modifier.width(280.dp)) {
                Mark(Modifier.size(40.dp))
                Text("Settings", Modifier.padding(top = 18.dp), style = MaterialTheme.typography.displaySmall)
                Text(
                    "AirPlayer $version\nNot made by or affiliated with Apple.",
                    Modifier.padding(top = 12.dp).width(230.dp), color = CloudDim, style = MaterialTheme.typography.bodyMedium,
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Setting(
                    "Name", "What this TV is called on your devices", onRename, Modifier.focusRequester(rememberInitialFocus()),
                ) { Value(deviceName) }
                Setting(
                    "Ask new devices for a code", "The code appears on this TV when they connect", { onPinRequiredChange(!pinRequired) },
                    Modifier.semantics { role = Role.Switch; toggleableState = ToggleableState(pinRequired) },
                ) { Toggle(pinRequired) }
                if (rememberedDevices > 0) {
                    Setting("Forget devices", "They will need a new code", { confirmForget = true }) { Value("$rememberedDevices remembered") }
                }
                if (!opensByItself) {
                    Setting("Open by itself", "Needs \"Display over other apps\"", onAllowOpening) { Value("Off") }
                }
                Setting("Licences", "Free software under the GPLv3, without warranty", onLicences) {}
            }
        }
        if (confirmForget) {
            ConfirmDialog(
                title = "Forget all devices?",
                message = "While codes are on, each device has to enter a new one before it can play here again.",
                stay = "Keep them", confirm = "Forget all",
                onConfirm = { confirmForget = false; onForgetDevices() },
                onDismiss = { confirmForget = false },
            )
        }
    }
}

@Composable
private fun Setting(title: String, text: String, onClick: () -> Unit, modifier: Modifier = Modifier, value: @Composable () -> Unit) {
    Selectable(onClick, modifier.fillMaxWidth(), corner = 18, grow = 1.02f) {
        Row(
            Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(text, style = MaterialTheme.typography.bodyMedium)
            }
            value()
        }
    }
}

@Composable
private fun Value(text: String) =
    Text(text, Modifier.width(150.dp), style = MaterialTheme.typography.labelLarge, textAlign = androidx.compose.ui.text.style.TextAlign.End, maxLines = 2, overflow = TextOverflow.Ellipsis)

@Composable
private fun Toggle(on: Boolean) {
    val color = LocalContentColor.current
    Canvas(Modifier.size(48.dp, 28.dp)) {
        val r = size.height / 2
        drawRoundRect(color.copy(alpha = if (on) 1f else 0.28f), cornerRadius = CornerRadius(r))
        drawCircle(if (!on) color else if (color == Ink) Cloud else Ink, r * 0.72f, Offset(if (on) size.width - r else r, r))
    }
}
