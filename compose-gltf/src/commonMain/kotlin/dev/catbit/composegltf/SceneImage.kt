package dev.catbit.composegltf

import androidx.compose.ui.graphics.ImageBitmap

/** Encodes an image, such as one from [SceneState.captureImage], to save or send it. */
expect fun ImageBitmap.encodeToPng(): ByteArray
