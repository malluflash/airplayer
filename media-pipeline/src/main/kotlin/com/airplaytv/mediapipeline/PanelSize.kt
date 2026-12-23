package com.airplaytv.mediapipeline

import android.annotation.SuppressLint

/**
 * The real size of the TV's panel. Many 4K TVs run Android at 1080p and only play video at the full size,
 * which they say in a system property. Null when they do not say, and then Android's own answer has to do.
 */
@SuppressLint("PrivateApi")
fun panelSize(): Pair<Int, Int>? = try {
    val get = Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
    listOf("vendor.display-size", "sys.display-size").firstNotNullOfOrNull { parsePanelSize(get.invoke(null, it) as? String) }
} catch (_: ReflectiveOperationException) {
    null
}

internal fun parsePanelSize(text: String?): Pair<Int, Int>? {
    val (width, height) = text?.trim()?.split("x")?.mapNotNull(String::toIntOrNull)?.takeIf { it.size == 2 } ?: return null
    return (width to height).takeIf { width in 640..8192 && height in 360..4608 }
}
