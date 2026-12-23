package com.airplaytv.tvui

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text

/** Anything the remote can select: quiet at rest, bright when focused. */
@Composable
internal fun Selectable(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    corner: Int = 14,
    grow: Float = 1.04f,
    content: @Composable () -> Unit,
) {
    // Surface learns of focus from events, and misses the one that comes as a screen opens; this does not.
    var focused by remember { mutableStateOf(false) }
    val container = if (focused) Cloud else Cloud.copy(alpha = 0.12f)
    val text = if (focused) Ink else Cloud
    Surface(
        onClick = onClick,
        modifier = modifier.onFocusChanged { focused = it.isFocused },
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(corner.dp)),
        scale = ClickableSurfaceDefaults.scale(scale = if (focused) grow else 1f, focusedScale = grow),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = container, contentColor = text,
            focusedContainerColor = container, focusedContentColor = text,
            pressedContainerColor = Sun, pressedContentColor = Ink,
        ),
    ) { content() }
}

@Composable
internal fun ActionButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, @DrawableRes icon: Int? = null, corner: Int = 14, tall: Boolean = false) {
    Selectable(onClick, modifier, corner) {
        Row(
            (if (tall) Modifier.fillMaxHeight() else Modifier).padding(horizontal = 22.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            icon?.let { Icon(painterResource(it), null, Modifier.size(20.dp)) }
            Text(text, style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** Requests focus for the returned requester's owner once it is on screen. */
@Composable
internal fun rememberInitialFocus(): FocusRequester {
    val requester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { } // whatever was focused before must be gone first
        requester.requestFocus()
    }
    return requester
}

/** A question over whatever is showing. The harmless answer is selected first, and Back means the same. */
@Composable
fun ConfirmDialog(title: String, message: String, stay: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    BackHandler(onBack = onDismiss)
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.62f)), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 460.dp).background(Color(0xFF1A2442), RoundedCornerShape(24.dp)).padding(32.dp)
                .focusProperties { onExit = { cancelFocusChange() } }.focusGroup(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(title, color = Cloud, style = MaterialTheme.typography.headlineSmall)
            Text(message, color = CloudDim, style = MaterialTheme.typography.bodyLarge)
            Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                ActionButton(stay, onDismiss, Modifier.focusRequester(rememberInitialFocus()))
                ActionButton(confirm, onConfirm)
            }
        }
    }
}
