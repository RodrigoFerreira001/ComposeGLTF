package dev.catbit.composegltf.internal

/**
 * A model that exists for its material: a transparent one, which ghosted nodes borrow.
 *
 * Whether a material blends is fixed when it is built, and only gltfio knows how to build one that
 * fits the geometry it loads. Asking it for a triangle works alike on every platform.
 */
internal fun ghostModel(): ByteArray {
    val json = """{"asset":{"version":"2.0"},"scene":0,"scenes":[{"nodes":[0]}],"nodes":[{"name":"0","mesh":0}],
        "meshes":[{"primitives":[{"attributes":{"POSITION":0,"NORMAL":0},"material":0}]}],
        "materials":[{"alphaMode":"BLEND","pbrMetallicRoughness":{"metallicFactor":0,"roughnessFactor":1}}],
        "accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3","min":[0,0,0],"max":[1,1,1]}],
        "bufferViews":[{"buffer":0,"byteLength":36}],"buffers":[{"byteLength":36}]}"""
    val positions = ByteArray(36).also { bytes ->
        // Ones, as little-endian floats, in x of the 2nd vertex and in y and z of the 3rd.
        for (float in intArrayOf(3, 7, 8)) {
            bytes[float * 4 + 2] = 0x80.toByte()
            bytes[float * 4 + 3] = 0x3F
        }
    }
    return packGlb(json.encodeToByteArray(), positions)
}

private fun packGlb(json: ByteArray, binary: ByteArray): ByteArray {
    fun int(value: Int) = ByteArray(4) { (value shr (8 * it)).toByte() }
    val padded = json + ByteArray((4 - json.size % 4) % 4) { ' '.code.toByte() }
    val chunks = int(padded.size) + "JSON".encodeToByteArray() + padded +
        int(binary.size) + "BIN\u0000".encodeToByteArray() + binary
    return "glTF".encodeToByteArray() + int(2) + int(12 + chunks.size) + chunks
}
