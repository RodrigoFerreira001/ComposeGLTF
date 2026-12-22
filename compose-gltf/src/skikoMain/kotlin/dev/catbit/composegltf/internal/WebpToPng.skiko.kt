package dev.catbit.composegltf.internal

import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Codec
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorSpace
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Data
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.impl.use

internal actual fun webpToPng(data: ByteArray, offset: Int, length: Int): ByteArray? = try {
    Data.makeFromBytes(data, offset, length).use { encoded ->
        Codec.makeFromData(encoded).use { codec ->
            Bitmap().use { bitmap ->
                val alpha = if (codec.isOpaque) ColorAlphaType.OPAQUE else ColorAlphaType.UNPREMUL
                bitmap.allocPixels(ImageInfo(codec.width, codec.height, ColorType.RGBA_8888, alpha, ColorSpace.sRGB))
                codec.readPixels(bitmap)
                Image.makeFromBitmap(bitmap).use { image -> image.encodeToData(EncodedImageFormat.PNG)?.use { it.bytes } }
            }
        }
    }
} catch (_: Exception) {
    null
}
