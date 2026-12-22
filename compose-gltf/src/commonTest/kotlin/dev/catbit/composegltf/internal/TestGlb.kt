package dev.catbit.composegltf.internal

/** Packs [json] and [binary] as a GLB. */
fun glb(json: String, binary: ByteArray = ByteArray(0)): ByteArray {
    fun ByteArray.padded(with: Char) = this + ByteArray((4 - size % 4) % 4) { with.code.toByte() }
    fun int(value: Int) = ByteArray(4) { (value shr (8 * it)).toByte() }

    val jsonChunk = json.encodeToByteArray().padded(' ')
    val binaryChunk = binary.padded('\u0000')
    var chunks = int(jsonChunk.size) + "JSON".encodeToByteArray() + jsonChunk
    if (binary.isNotEmpty()) chunks += int(binaryChunk.size) + "BIN\u0000".encodeToByteArray() + binaryChunk
    return "glTF".encodeToByteArray() + int(2) + int(12 + chunks.size) + chunks
}
