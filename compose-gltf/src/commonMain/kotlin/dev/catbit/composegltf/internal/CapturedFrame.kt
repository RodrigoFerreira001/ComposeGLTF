package dev.catbit.composegltf.internal

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import kotlin.math.roundToInt
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** @param rgba premultiplied pixels, from the top row down */
internal class CapturedFrame(val width: Int, val height: Int, val rgba: ByteArray) {

    private var image: ImageBitmap? = null
    private val lock = Mutex()

    /** The frame as seen on screen, where [background] is Compose's. Uses the pixels up. */
    suspend fun toImage(background: Color): ImageBitmap = lock.withLock {
        image ?: blendWith(background).also { image = it }
    }

    private fun blendWith(background: Color): ImageBitmap {
        val back = intArrayOf(background.red.toByteRange(), background.green.toByteRange(), background.blue.toByteRange())
        for (pixel in rgba.indices step 4) {
            val uncovered = 255 - (rgba[pixel + 3].toInt() and 0xFF)
            if (uncovered == 0) continue
            for (channel in 0..2) {
                val front = rgba[pixel + channel].toInt() and 0xFF
                rgba[pixel + channel] = (front + back[channel] * uncovered / 255).coerceAtMost(255).toByte()
            }
            rgba[pixel + 3] = -1
        }
        return opaqueImage(width, height, rgba)
    }

    private fun Float.toByteRange() = (this * 255).roundToInt()
}

/** @param rgba pixels from the top row down */
internal expect fun opaqueImage(width: Int, height: Int, rgba: ByteArray): ImageBitmap
