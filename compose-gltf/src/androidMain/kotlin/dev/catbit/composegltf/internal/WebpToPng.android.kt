package dev.catbit.composegltf.internal

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream

internal actual fun webpToPng(data: ByteArray, offset: Int, length: Int): ByteArray? {
    val options = BitmapFactory.Options().apply { inPremultiplied = false }
    val bitmap = BitmapFactory.decodeByteArray(data, offset, length, options) ?: return null
    return try {
        ByteArrayOutputStream().takeIf { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }?.toByteArray()
    } finally {
        bitmap.recycle()
    }
}

internal actual val hasThreads = true
