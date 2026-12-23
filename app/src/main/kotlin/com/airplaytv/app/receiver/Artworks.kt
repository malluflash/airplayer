package com.airplaytv.app.receiver

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.airplaytv.airplay.control.Artwork

/** A cover ready to show, and a tiny copy that, stretched over the screen, makes a soft backdrop. */
class Cover(val picture: Bitmap, val backdrop: Bitmap)

/** Never decodes at more than about twice [size], whatever the sender claims. Null if it is not a picture. */
fun Artwork.decode(size: Int = 720): Cover? = try {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    options.inJustDecodeBounds = false
    options.inSampleSize = Integer.highestOneBit((maxOf(options.outWidth, options.outHeight) / size).coerceAtLeast(1))
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.let { picture ->
        // Down in steps so that every pixel counts, then up in steps so that no edges show.
        Cover(picture, listOf(48, 12, 4, 8, 16, 32, 64).fold(picture) { image, side -> Bitmap.createScaledBitmap(image, side, side, true) })
    }
} catch (e: Exception) {
    Log.w("AirPlayControl", "unreadable cover: ${e.javaClass.simpleName}")
    null
}
