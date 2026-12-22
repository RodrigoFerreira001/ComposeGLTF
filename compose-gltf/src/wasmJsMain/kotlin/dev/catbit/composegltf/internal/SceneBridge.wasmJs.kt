@file:OptIn(ExperimentalWasmJsInterop::class, UnsafeWasmMemoryApi::class)

package dev.catbit.composegltf.internal

import kotlin.wasm.unsafe.UnsafeWasmMemoryApi
import kotlin.wasm.unsafe.WebAssembly
import kotlin.wasm.unsafe.wasmMemory
import kotlin.wasm.unsafe.withScopedMemoryAllocator

private const val CHUNK_SIZE = 1 shl 20

internal actual fun ByteArray.forEachJsChunk(offset: Int, length: Int, write: (position: Int, chunk: JsAny) -> Unit) {
    // JS cannot see inside a Kotlin array, only linear memory. Going through it is far faster than
    // crossing the boundary once per byte.
    withScopedMemoryAllocator { allocator ->
        val memory = allocator.allocate(CHUNK_SIZE)
        for (position in 0 until length step CHUNK_SIZE) {
            val size = minOf(CHUNK_SIZE, length - position)
            for (i in 0 until size) (memory + i).storeByte(this[offset + position + i])
            write(position, view(wasmMemory, memory.address.toInt(), size))
        }
    }
}

private fun view(memory: WebAssembly.Memory, address: Int, size: Int): JsAny =
    js("new Int8Array(memory.buffer, address, size)")

internal actual fun JsAny.copyToByteArray(size: Int): ByteArray {
    val source = this
    val copy = ByteArray(size)
    withScopedMemoryAllocator { allocator ->
        val memory = allocator.allocate(CHUNK_SIZE)
        for (position in 0 until size step CHUNK_SIZE) {
            val count = minOf(CHUNK_SIZE, size - position)
            copyToMemory(source, position, count, wasmMemory, memory.address.toInt())
            for (i in 0 until count) copy[position + i] = (memory + i).loadByte()
        }
    }
    return copy
}

private fun copyToMemory(source: JsAny, position: Int, count: Int, memory: WebAssembly.Memory, address: Int): Unit =
    js("{ new Uint8Array(memory.buffer, address, count).set(source.subarray(position, position + count)); }")
