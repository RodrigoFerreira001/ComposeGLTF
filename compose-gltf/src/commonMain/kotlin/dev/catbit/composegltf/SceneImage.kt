package dev.catbit.composegltf

import androidx.compose.ui.graphics.ImageBitmap

/**
 * Encodes an image, such as one from [SceneState.captureImage], to save or send it.
 *
 * It takes a while for large images, so call it away from the UI thread.
 *
 * @return the contents of a PNG file
 */
expect fun ImageBitmap.encodeToPng(): ByteArray
