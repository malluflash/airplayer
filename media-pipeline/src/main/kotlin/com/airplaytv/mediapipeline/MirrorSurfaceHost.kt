package com.airplaytv.mediapipeline

import android.view.Surface
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Bridges the TV UI's `SurfaceView` (created/destroyed on the main thread as
 * screens change) to [VideoDecoderPipeline] (configured from a background
 * connection-handling coroutine), since MediaCodec needs a real
 * [android.view.Surface] to render into and the two lifecycles don't line up.
 */
@Singleton
class MirrorSurfaceHost @Inject constructor() {

    private val _surface = MutableStateFlow<Surface?>(null)
    val surface: StateFlow<Surface?> = _surface.asStateFlow()

    fun provide(surface: Surface?) {
        _surface.value = surface
    }

    private val _aspectRatio = MutableStateFlow<Float?>(null)

    /** Width / height of the decoded picture; changes when the phone rotates. */
    val aspectRatio: StateFlow<Float?> = _aspectRatio.asStateFlow()

    fun reportAspectRatio(ratio: Float) {
        _aspectRatio.value = ratio
    }

    suspend fun awaitSurface(): Surface = surface.filterNotNull().first()
}
