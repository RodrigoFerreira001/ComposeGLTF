package dev.catbit.composegltf.internal

import kotlin.io.encoding.Base64

/** 32x32, the left half red and the right half blue. */
val opaqueWebp = Base64.decode(
    "UklGRmIAAABXRUJQVlA4IFYAAABwBACdASogACAAPn0wkkekoyGhN+gAkA+JZAC1FoB+IH7AcYAB+fwGfdepgAD+7nCH/+LOHGOfr//ftEob+f+uX3qI8ftEof+BO/gTEzKk1+0l5yOAAA==",
)

/** 32x32, the left half (200, 100, 50) but fully transparent, and the right half blue at half opacity. */
val transparentWebp = Base64.decode(
    "UklGRogAAABXRUJQVlA4WAoAAAAQAAAAHwAAHwAAQUxQSBMAAAABDzCAERFCLJjMXzqC/oj+B/UGAFZQOCBOAAAAMAQAnQEqIAAgAD6FLpRHpSIiITf6qACgEIlkAL9ngfgH4gcIADl3JIkAAP67t//KTdP4Sv/z0xEW2jL/vvS3YLuwX3U/cz6zuJEUkwAA",
)

/** A quad of 2x2 facing +Z (node 1), unlit so that it shows the colors of its texture, as written by glTF-Transform. */
fun texturedQuad(
    image: ByteArray = opaqueWebp,
    texture: String = """{"extensions":{"EXT_texture_webp":{"source":0}}}""",
    images: String = """{"mimeType":"image/webp","bufferView":3}""",
): ByteArray {
    val positions = floatArrayOf(-1f, -1f, 0f, 1f, -1f, 0f, 1f, 1f, 0f, -1f, 1f, 0f)
    val coordinates = floatArrayOf(0f, 1f, 1f, 1f, 1f, 0f, 0f, 0f)
    fun bytes(value: Int, count: Int) = List(count) { (value shr (8 * it)).toByte() }
    val geometry = (positions + coordinates).flatMap { bytes(it.toRawBits(), 4) } +
        intArrayOf(0, 1, 2, 0, 2, 3).flatMap { bytes(it, 2) }
    return glb(
        """{"asset":{"version":"2.0"},"scene":0,"scenes":[{"nodes":[0]}],
        "extensionsUsed":["EXT_texture_webp","KHR_materials_unlit"],"extensionsRequired":["EXT_texture_webp"],
        "nodes":[{"name":"group","children":[1]},{"name":"quad","mesh":0}],
        "meshes":[{"primitives":[{"attributes":{"POSITION":0,"TEXCOORD_0":1},"indices":2,"material":0}]}],
        "materials":[{"extensions":{"KHR_materials_unlit":{}},"pbrMetallicRoughness":{"baseColorTexture":{"index":0}}}],
        "textures":[$texture],"images":[$images],
        "accessors":[{"bufferView":0,"componentType":5126,"count":4,"type":"VEC3","min":[-1,-1,0],"max":[1,1,0]},
          {"bufferView":1,"componentType":5126,"count":4,"type":"VEC2"},
          {"bufferView":2,"componentType":5123,"count":6,"type":"SCALAR"}],
        "bufferViews":[{"buffer":0,"byteLength":48},{"buffer":0,"byteOffset":48,"byteLength":32},
          {"buffer":0,"byteOffset":80,"byteLength":12},{"buffer":0,"byteOffset":92,"byteLength":${image.size}}],
        "buffers":[{"byteLength":${92 + image.size}}]}""",
        geometry.toByteArray() + image,
    )
}

/** The file that the engine gets. */
internal fun fileForEngine(document: GlbDocument, data: ByteArray): ByteArray {
    val file = ByteArray(document.size)
    document.forEachPart(data) { position, bytes, offset, length -> bytes.copyInto(file, position, offset, offset + length) }
    return file
}
