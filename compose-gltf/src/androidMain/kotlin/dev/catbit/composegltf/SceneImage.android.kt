package dev.catbit.composegltf

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import java.io.ByteArrayOutputStream

actual fun ImageBitmap.encodeToPng(): ByteArray = ByteArrayOutputStream().use { output ->
    check(asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, output))
    output.toByteArray()
}
