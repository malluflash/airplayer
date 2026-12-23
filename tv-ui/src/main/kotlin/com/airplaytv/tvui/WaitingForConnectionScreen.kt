package com.airplaytv.tvui

import android.text.format.DateFormat
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import java.util.Calendar

/**
 * Home: shown while nothing is connected. [deviceName] is what this TV is called
 * on the sender's list. With [pinRequired], new senders are shown a code when
 * they connect. [onAllowOpening], when non-null, asks for the permission to open
 * when a phone connects.
 */
@Composable
fun WaitingForConnectionScreen(
    deviceName: String,
    online: Boolean = true,
    pinRequired: Boolean = false,
    onSettingsClick: () -> Unit = {},
    onAllowOpening: (() -> Unit)? = null,
) {
    val now = rememberNow()
    val sky = skyAt(now.get(Calendar.HOUR_OF_DAY))
    val focus = rememberInitialFocus()
    SkyBackground(sky) {
        Receiving(sky.light, Modifier.align(Alignment.TopEnd).offset(x = (-61).dp, y = 67.dp).size(320.dp), active = online)

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 56.dp, vertical = 34.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Mark(Modifier.size(28.dp))
                Text("AirPlayer", style = MaterialTheme.typography.titleMedium)
            }
            Text(DateFormat.getTimeFormat(LocalContext.current).format(now.time), style = MaterialTheme.typography.titleMedium)
        }

        Column(Modifier.align(Alignment.TopStart).padding(start = 56.dp, top = 122.dp).width(500.dp)) {
            Text(if (online) "Ready on" else "Not connected", color = sky.light, style = MaterialTheme.typography.titleMedium)
            Text(
                deviceName,
                Modifier.padding(top = 4.dp, bottom = 14.dp),
                style = if (deviceName.length > 17) MaterialTheme.typography.displaySmall else MaterialTheme.typography.displayLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                when {
                    !online -> "Connect this TV to the same network as your phone, using Wi-Fi or a cable."
                    pinRequired -> "Pick this TV on your iPhone, iPad or Mac. New devices enter a code that appears here."
                    else -> "Pick this TV on your iPhone, iPad or Mac."
                },
                Modifier.width(420.dp), color = CloudDim, style = MaterialTheme.typography.bodyLarge,
            )
        }

        Row(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = 56.dp, vertical = 38.dp).height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            HowTo(R.drawable.ic_mirror, "Mirror your screen", "Open Control Center, then tap Screen Mirroring", Modifier.weight(1f))
            if (onAllowOpening == null) {
                HowTo(R.drawable.ic_video, "Play a video", "Tap the AirPlay button in the app you're watching", Modifier.weight(1f))
            } else {
                Selectable(onAllowOpening, Modifier.weight(1f).fillMaxHeight().focusRequester(focus), corner = 18, grow = 1.02f) {
                    HowToText(R.drawable.ic_open, "Open by itself", "Allow \"Display over other apps\" so this opens when you connect")
                }
            }
            ActionButton(
                "Settings", onSettingsClick,
                Modifier.fillMaxHeight().then(if (onAllowOpening == null) Modifier.focusRequester(focus) else Modifier),
                icon = R.drawable.ic_settings, corner = 18, tall = true,
            )
        }
    }
}

@Composable
private fun HowTo(@DrawableRes icon: Int, title: String, text: String, modifier: Modifier) =
    Row(modifier.fillMaxHeight().background(Ink.copy(alpha = 0.36f), RoundedCornerShape(18.dp))) { HowToText(icon, title, text) }

@Composable
private fun HowToText(@DrawableRes icon: Int, title: String, text: String) {
    Row(Modifier.padding(18.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Icon(painterResource(icon), null, Modifier.size(28.dp))
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(text, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
