package com.airplaytv.tvui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import java.util.Calendar

/** The code a new device has to enter. */
@Composable
fun PinScreen(code: String, onCancel: () -> Unit) {
    SkyBackground(skyAt(rememberNow().get(Calendar.HOUR_OF_DAY)), lightAt = Offset(0.5f, 0.5f)) {
        Column(
            Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text("A new device wants to connect", style = MaterialTheme.typography.displaySmall)
            Text(
                "Enter this code on it to let it play on this TV.",
                Modifier.padding(top = 8.dp, bottom = 36.dp), color = CloudDim, style = MaterialTheme.typography.bodyLarge,
            )
            Row(
                Modifier.clearAndSetSemantics { contentDescription = code.toList().joinToString(" ") },
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                code.forEach { digit ->
                    Box(Modifier.size(108.dp, 136.dp).background(Cloud, RoundedCornerShape(22.dp)), Alignment.Center) {
                        Text(digit.toString(), color = Ink, fontSize = 84.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
            Text(
                "Didn't expect this?",
                Modifier.padding(top = 36.dp, bottom = 16.dp), color = CloudDim, style = MaterialTheme.typography.bodyLarge,
            )
            ActionButton("Don't allow", onCancel, Modifier.focusRequester(rememberInitialFocus()))
        }
    }
}
