package dev.catbit.composegltf.internal

/**
 * Two quads sharing one material, "same" twice, facing +Z at x = -1 (node 1) and x = 1 (node 2). Each
 * one is made of two primitives. Node 0 is their parent, and node 3 is empty.
 */
fun twoQuads(): ByteArray {
    val positions = floatArrayOf(-.8f, -.8f, 0f, .8f, -.8f, 0f, .8f, .8f, 0f, -.8f, .8f, 0f)
    val normals = FloatArray(12) { if (it % 3 == 2) 1f else 0f }
    val indices = intArrayOf(0, 1, 2, 0, 2, 3)
    fun bytes(value: Int, count: Int) = List(count) { (value shr (8 * it)).toByte() }
    val buffer = (positions + normals).flatMap { bytes(it.toRawBits(), 4) } + indices.flatMap { bytes(it, 2) }
    val attributes = """"attributes":{"POSITION":0,"NORMAL":1},"material":0"""
    return glb(
        """{"asset":{"version":"2.0"},"scene":0,"scenes":[{"nodes":[0]}],
        "nodes":[{"name":"group","children":[1,2,3]},
          {"name":"same","mesh":0,"translation":[-1,0,0]},{"name":"same","mesh":1,"translation":[1,0,0]},{"name":"empty"}],
        "meshes":[{"name":"m","primitives":[{$attributes,"indices":2},{$attributes,"indices":3}]},
          {"name":"m","primitives":[{$attributes,"indices":2},{$attributes,"indices":3}]}],
        "materials":[{"pbrMetallicRoughness":{"baseColorFactor":[0.5,0.5,0.5,1],"metallicFactor":0}}],
        "accessors":[{"bufferView":0,"componentType":5126,"count":4,"type":"VEC3","min":[-0.8,-0.8,0],"max":[0.8,0.8,0]},
          {"bufferView":1,"componentType":5126,"count":4,"type":"VEC3"},
          {"bufferView":2,"componentType":5123,"count":3,"type":"SCALAR"},
          {"bufferView":2,"byteOffset":6,"componentType":5123,"count":3,"type":"SCALAR"}],
        "bufferViews":[{"buffer":0,"byteLength":48},{"buffer":0,"byteOffset":48,"byteLength":48},{"buffer":0,"byteOffset":96,"byteLength":12}],
        "buffers":[{"byteLength":108}]}""",
        buffer.toByteArray(),
    )
}
