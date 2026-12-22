@file:OptIn(ExperimentalWasmJsInterop::class)

package dev.catbit.composegltf.internal

import org.khronos.webgl.Int8Array
import org.khronos.webgl.Uint8ClampedArray

internal actual fun ByteArray.forEachJsChunk(offset: Int, length: Int, write: (position: Int, chunk: JsAny) -> Unit) {
    // A ByteArray is an Int8Array here: this is only a view.
    write(0, unsafeCast<Int8Array>().subarray(offset, offset + length).unsafeCast<JsAny>())
}

internal actual fun JsAny.copyToByteArray(size: Int): ByteArray =
    Int8Array(unsafeCast<Uint8ClampedArray>().buffer).unsafeCast<ByteArray>()
