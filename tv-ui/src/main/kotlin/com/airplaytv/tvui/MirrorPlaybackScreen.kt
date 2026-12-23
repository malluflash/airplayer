package com.airplaytv.tvui

import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.viewinterop.AndroidView
import android.view.Surface as AndroidSurface

/**
 * Full-screen video surface for an active mirroring session. [onSurfaceAvailable]/[onSurfaceDestroyed]
 * let the caller bridge this view's [android.view.Surface] to the decoder,
 * which lives outside Compose (see `MirrorSurfaceHost`).
 */
@Composable
fun MirrorPlaybackScreen(
    aspectRatio: Float?,
    onSurfaceAvailable: (AndroidSurface) -> Unit,
    onSurfaceDestroyed: () -> Unit,
    modifier: Modifier = Modifier,
    aboveOtherVideo: Boolean = false,
) {
    Box(modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
    AndroidView(
        modifier = when {
            aspectRatio == null -> Modifier.fillMaxSize()
            else -> Modifier.aspectRatio(aspectRatio, matchHeightConstraintsFirst = aspectRatio < 16f / 9f)
        },
        factory = { context ->
            SurfaceView(context).apply {
                keepScreenOn = true
                setZOrderMediaOverlay(aboveOtherVideo)
                holder.addCallback(
                    object : SurfaceHolder.Callback {
                        override fun surfaceCreated(holder: SurfaceHolder) {
                            onSurfaceAvailable(holder.surface)
                        }

                        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

                        override fun surfaceDestroyed(holder: SurfaceHolder) {
                            onSurfaceDestroyed()
                        }
                    },
                )
            }
        },
    )
    }

    DisposableEffect(Unit) {
        onDispose { onSurfaceDestroyed() }
    }
}
