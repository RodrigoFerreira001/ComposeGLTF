package dev.catbit.composegltf.internal

/**
 * Decodes the image at `data[offset..<offset + length]`, or returns `null` if that is not possible.
 *
 * Colors under transparent pixels are kept: materials may use them, as alpha is not always opacity.
 */
internal expect fun webpToPng(data: ByteArray, offset: Int, length: Int): ByteArray?

/** Whether work can be done without holding up the UI, which on the web it cannot. */
internal expect val hasThreads: Boolean
