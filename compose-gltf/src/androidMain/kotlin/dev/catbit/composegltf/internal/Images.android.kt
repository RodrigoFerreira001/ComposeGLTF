package dev.catbit.composegltf.internal

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.nio.ByteBuffer

internal actual fun opaqueImage(width: Int, height: Int, rgba: ByteArray): ImageBitmap =
    Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        .apply { copyPixelsFromBuffer(ByteBuffer.wrap(rgba)) }
        .asImageBitmap()
