package dev.catbit.composegltf.internal

import dev.catbit.composegltf.SceneLoadException
import dev.catbit.composegltf.SceneNode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The node tree of a glTF file, plus that file rewritten so the engine can refer back to it.
 *
 * gltfio exposes entities, not node indices, and its names are not reliable identities: unnamed
 * nodes borrow the name of their mesh, and names may repeat. So [head] replaces every `node.name`
 * with the node's index before gltfio sees the file. Whatever entity a pick returns, its name is
 * then exactly one entry of [nodes], on every platform.
 *
 * The file handed to the engine is [head] followed by `data[tailOffset..<tailOffset + tailLength]`,
 * which spares a full copy of the binary chunk, and by [images]: the WebP textures as PNG, since
 * Filament's binaries are built without support for WebP and would leave them black.
 */
internal class GlbDocument private constructor(
    val nodes: List<SceneNode>,
    val head: ByteArray,
    val tailOffset: Int,
    val tailLength: Int,
    private val images: List<ByteArray> = emptyList(),
) {
    val size: Int get() = head.size + tailLength + images.sumOf { it.size }

    /** Goes through the file to hand to the engine, given the [data] this was parsed from. */
    inline fun forEachPart(data: ByteArray, write: (position: Int, bytes: ByteArray, offset: Int, length: Int) -> Unit) {
        write(0, head, 0, head.size)
        if (tailLength > 0) write(head.size, data, tailOffset, tailLength)
        var position = head.size + tailLength
        images.forEach {
            write(position, it, 0, it.size)
            position += it.size
        }
    }

    companion object {

        private const val MAGIC = 0x46546C67 // "glTF"
        private const val CHUNK_JSON = 0x4E4F534A
        private const val CHUNK_BINARY = 0x004E4942
        private const val HEADER_SIZE = 12
        private const val CHUNK_HEADER_SIZE = 8
        private const val WEBP_EXTENSION = "EXT_texture_webp"
        private const val WEBP = "image/webp"

        private val COMPONENTS = mapOf(
            "SCALAR" to 1L, "VEC2" to 2L, "VEC3" to 3L, "VEC4" to 4L, "MAT2" to 4L, "MAT3" to 9L, "MAT4" to 16L,
        )
        private val COMPONENT_SIZES =
            mapOf<Long?, Long>(5120L to 1L, 5121L to 1L, 5122L to 2L, 5123L to 2L, 5125L to 4L, 5126L to 4L)

        suspend fun parse(data: ByteArray): GlbDocument {
            val isBinary = data.size >= HEADER_SIZE && data.readInt(0) == MAGIC
            return try {
                if (isBinary) parseBinary(data) else parseText(data)
            } catch (e: CancellationException) {
                throw e
            } catch (e: SceneLoadException) {
                throw e
            } catch (e: Exception) {
                throw SceneLoadException("Not a valid glTF/GLB file", e)
            }
        }

        private suspend fun parseBinary(data: ByteArray): GlbDocument {
            val version = data.readInt(4)
            if (version != 2) throw SceneLoadException("Unsupported GLB version $version")

            val length = data.readInt(8)
            if (length !in (HEADER_SIZE + CHUNK_HEADER_SIZE)..data.size) {
                throw SceneLoadException("Truncated GLB: the header declares $length bytes, got ${data.size}")
            }
            val jsonLength = data.readInt(HEADER_SIZE)
            val jsonStart = HEADER_SIZE + CHUNK_HEADER_SIZE
            if (data.readInt(HEADER_SIZE + 4) != CHUNK_JSON || jsonLength !in 0..(length - jsonStart)) {
                throw SceneLoadException("Malformed GLB: the first chunk must be JSON")
            }

            val root = parseJson(data.decodeToString(jsonStart, jsonStart + jsonLength))
            val chunkStart = jsonStart + jsonLength
            val binaryStart = chunkStart + CHUNK_HEADER_SIZE
            val binaryLength = if (binaryStart > length) 0 else data.readInt(chunkStart).coerceIn(0, length - binaryStart)
            checkRanges(root, binaryLength)

            val webp = webpImages(root)
            if (webp.isEmpty()) {
                val head = head(rewrite(withoutWebpExtension(root)), length - chunkStart)
                return GlbDocument(readNodes(root), head, chunkStart, length - chunkStart)
            }
            val converted = if (hasThreads) coroutineScope {
                webp.map { image -> async(Dispatchers.Default) { convertImage(root, image, data, binaryStart) } }.awaitAll()
            } else webp.map { image ->
                delay(1) // Lets the page draw a frame, as each image may take a tenth of a second or two.
                convertImage(root, image, data, binaryStart)
            }
            val pngLength = converted.sumOf { it.size }
            val padding = ByteArray((4 - (binaryLength + pngLength) % 4) % 4)
            val json = rewrite(withImages(withoutWebpExtension(root), webp, converted, binaryLength))
            // The header of the binary chunk changes too, so it moves from the tail to the head.
            val newBinaryLength = binaryLength + pngLength + padding.size
            val head = head(json, CHUNK_HEADER_SIZE + newBinaryLength, extra = CHUNK_HEADER_SIZE)
            head.writeInt(head.size - 8, newBinaryLength)
            head.writeInt(head.size - 4, CHUNK_BINARY)
            return GlbDocument(readNodes(root), head, binaryStart, binaryLength, converted + padding)
        }

        /** The header and JSON of a GLB with [rest] more bytes, the first [extra] of which are left room for. */
        private fun head(text: String, rest: Int, extra: Int = 0): ByteArray {
            val json = text.encodeToByteArray()
            val jsonStart = HEADER_SIZE + CHUNK_HEADER_SIZE
            val paddedJsonLength = (json.size + 3) / 4 * 4
            val head = ByteArray(jsonStart + paddedJsonLength + extra) { ' '.code.toByte() }
            head.writeInt(0, MAGIC)
            head.writeInt(4, 2)
            head.writeInt(8, jsonStart + paddedJsonLength + rest)
            head.writeInt(HEADER_SIZE, paddedJsonLength)
            head.writeInt(HEADER_SIZE + 4, CHUNK_JSON)
            json.copyInto(head, jsonStart)
            return head
        }

        /** The image to use for a texture: one that needs no conversion, if there is such an alternative. */
        private fun sourceOf(texture: JsonObject, images: List<JsonObject>): Int? {
            val plain = texture.long("source")?.toInt()
            val webp = ((texture["extensions"] as? JsonObject)?.get(WEBP_EXTENSION) as? JsonObject)?.long("source")?.toInt()
            return if (webp == null || plain != null && !images[plain].isWebp()) plain else webp
        }

        private fun JsonObject.isWebp() = string("mimeType") == WEBP || string("uri")?.startsWith("data:$WEBP") == true

        private fun webpImages(root: JsonObject): List<Int> {
            val images = root.objects("images")
            return root.objects("textures").mapNotNull { sourceOf(it, images) }.distinct().filter { images[it].isWebp() }
        }

        private fun convertImage(root: JsonObject, image: Int, data: ByteArray, binaryStart: Int): ByteArray {
            val view = root.objects("images")[image].long("bufferView")?.let { root.objects("bufferViews")[it.toInt()] }
            if (view == null || view.long("buffer") != 0L || "uri" in root.objects("buffers")[0]) {
                throw SceneLoadException("WebP textures are only supported in the binary chunk of a GLB")
            }
            val offset = binaryStart + (view.long("byteOffset") ?: 0).toInt()
            return webpToPng(data, offset, (view.long("byteLength") ?: 0).toInt())
                ?: throw SceneLoadException("The WebP texture in image $image could not be decoded")
        }

        /** Points textures straight at their images, instead of through the extension. */
        private fun withoutWebpExtension(root: JsonObject): JsonObject {
            val names = listOf("extensionsUsed", "extensionsRequired")
            if (names.none { JsonPrimitive(WEBP_EXTENSION) in (root[it] as? JsonArray).orEmpty() }) return root
            val images = root.objects("images")
            val textures = root.objects("textures").map { texture ->
                val extensions = (texture["extensions"] as? JsonObject).orEmpty() - WEBP_EXTENSION
                val source = sourceOf(texture, images)?.let { mapOf("source" to JsonPrimitive(it)) }.orEmpty()
                JsonObject(
                    texture - "extensions" + source +
                        if (extensions.isEmpty()) emptyMap() else mapOf("extensions" to JsonObject(extensions)),
                )
            }
            // These lists cannot be empty.
            val declared = names.associateWith { (root[it] as? JsonArray).orEmpty() - JsonPrimitive(WEBP_EXTENSION) }
            return JsonObject(
                root - names + declared.filterValues { it.isNotEmpty() }.mapValues { JsonArray(it.value) } +
                    ("textures" to JsonArray(textures)),
            )
        }

        /** Replaces [images] with [pngs], which are to follow the first [binaryLength] bytes of the binary chunk. */
        private fun withImages(root: JsonObject, images: List<Int>, pngs: List<ByteArray>, binaryLength: Int): JsonObject {
            val views = root.objects("bufferViews").toMutableList()
            val newImages = root.objects("images").toMutableList()
            var offset = binaryLength
            images.zip(pngs) { image, png ->
                newImages[image] = JsonObject(
                    newImages[image] + mapOf("mimeType" to JsonPrimitive("image/png"), "bufferView" to JsonPrimitive(views.size)),
                )
                views += JsonObject(
                    mapOf("buffer" to 0, "byteOffset" to offset, "byteLength" to png.size).mapValues { JsonPrimitive(it.value) },
                )
                offset += png.size
            }
            val buffers = root.objects("buffers").toMutableList()
            buffers[0] = JsonObject(buffers[0] + ("byteLength" to JsonPrimitive(offset)))
            return JsonObject(
                root + mapOf("bufferViews" to JsonArray(views), "images" to JsonArray(newImages), "buffers" to JsonArray(buffers)),
            )
        }

        private fun parseText(data: ByteArray): GlbDocument {
            val root = parseJson(data.decodeToString())
            checkRanges(root, chunkSize = 0)
            if (webpImages(root).isNotEmpty()) {
                throw SceneLoadException("WebP textures are only supported in the binary chunk of a GLB")
            }
            return GlbDocument(readNodes(root), rewrite(withoutWebpExtension(root)).encodeToByteArray(), data.size, 0)
        }

        private fun parseJson(text: String): JsonObject {
            val root = Json.parseToJsonElement(text.removePrefix("\uFEFF")) as? JsonObject
            if (root == null || "asset" !in root) throw SceneLoadException("Not a valid glTF/GLB file")
            root.objects("buffers").forEach { buffer ->
                val uri = buffer.string("uri")
                if (uri != null && !uri.startsWith("data:")) {
                    throw SceneLoadException("External buffer \"$uri\" is not supported; use a GLB")
                }
            }
            return root
        }

        /**
         * Makes sure that no accessor reaches beyond its buffer. The engine trusts them, and would
         * read somebody else's memory.
         */
        private fun checkRanges(root: JsonObject, chunkSize: Int) {
            fun fail(what: String): Nothing = throw SceneLoadException("Malformed glTF: $what is out of range")

            val buffers = root.objects("buffers")
            val views = root.objects("bufferViews")
            // Those with extensions, such as compressed ones, describe something else.
            fun isPlain(view: JsonObject) = "extensions" !in view
            views.forEachIndexed { index, view ->
                val buffer = view.long("buffer") ?: fail("the buffer of view $index")
                if (buffer !in buffers.indices) fail("the buffer of view $index")
                if (!isPlain(view)) return@forEachIndexed
                val declared = buffers[buffer.toInt()].long("byteLength") ?: 0
                val available = if ("uri" in buffers[buffer.toInt()]) declared else minOf(declared, chunkSize.toLong())
                val (offset, size) = (view.long("byteOffset") ?: 0) to (view.long("byteLength") ?: 0)
                if (offset < 0 || size < 0 || offset > available - size) fail("buffer view $index")
            }
            val accessors = root.objects("accessors")
            accessors.forEachIndexed { index, accessor ->
                if ((accessor.long("count") ?: 0) < 1) fail("the count of accessor $index")
                val view = accessor.long("bufferView") ?: return@forEachIndexed
                if (view !in views.indices) fail("the view of accessor $index")
                if (!isPlain(views[view.toInt()])) return@forEachIndexed
                val components = COMPONENTS[accessor.string("type")] ?: fail("the type of accessor $index")
                val size = components * (COMPONENT_SIZES[accessor.long("componentType")] ?: fail("the type of accessor $index"))
                val stride = views[view.toInt()].long("byteStride") ?: size
                val (offset, count) = (accessor.long("byteOffset") ?: 0) to (accessor.long("count") ?: 0)
                val limit = views[view.toInt()].long("byteLength") ?: 0
                if (offset < 0 || count !in 0..limit || stride !in 0..limit) fail("accessor $index")
                if (offset > limit - (stride * (count - 1) + size)) fail("accessor $index")
            }
            root.objects("meshes").forEachIndexed { index, mesh ->
                mesh.objects("primitives").forEach { primitive ->
                    val vertices = (primitive["attributes"] as? JsonObject)?.values.orEmpty().map { attribute ->
                        val accessor = (attribute as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
                        accessors.getOrNull(accessor ?: -1)?.long("count") ?: fail("an attribute of mesh $index")
                    }
                    if (vertices.toSet().size > 1) fail("an attribute of mesh $index")
                    val indices = primitive.long("indices") ?: return@forEach
                    val type = accessors.getOrNull(indices.toInt())?.takeIf { it.string("type") == "SCALAR" }?.long("componentType")
                    if (type != 5121L && type != 5123L && type != 5125L) fail("the indices of mesh $index")
                }
            }
        }

        private fun rewrite(root: JsonObject): String {
            val nodes = root["nodes"] as? JsonArray ?: return root.toString()
            val renamed = nodes.mapIndexed { index, node ->
                JsonObject((node as JsonObject) - "extras" + ("name" to JsonPrimitive(index.toString())))
            }
            return JsonObject(root + ("nodes" to JsonArray(renamed))).toString()
        }

        private fun readNodes(root: JsonObject): List<SceneNode> {
            val nodes = root.objects("nodes")
            val children = nodes.map { node ->
                (node["children"] as? JsonArray).orEmpty().map { (it as JsonPrimitive).content.toInt() }
            }
            val parents = arrayOfNulls<Int>(nodes.size)
            val siblingPosition = IntArray(nodes.size)
            children.forEachIndexed { parent, indices ->
                indices.forEachIndexed { position, child ->
                    if (child !in nodes.indices || parents[child] != null) {
                        throw SceneLoadException("Malformed glTF: node $child is not in a tree")
                    }
                    parents[child] = parent
                    siblingPosition[child] = position
                }
            }
            val reached = nodes.indices.filterTo(ArrayDeque()) { parents[it] == null }
            var treeSize = 0
            while (reached.isNotEmpty()) {
                treeSize++
                reached += children[reached.removeFirst()]
            }
            if (treeSize < nodes.size) throw SceneLoadException("Malformed glTF: cyclic nodes")

            var rootCount = 0
            nodes.indices.forEach { if (parents[it] == null) siblingPosition[it] = rootCount++ }

            val ownNames = nodes.map { it.string("name")?.takeIf(String::isNotEmpty) }
            val names = List(nodes.size) { index ->
                ownNames[index] ?: positionalPath(index, ownNames, parents, siblingPosition)
            }

            return nodes.mapIndexed { index, node ->
                val parent = parents[index]
                SceneNode(
                    index = index,
                    name = names[index],
                    hasOwnName = ownNames[index] != null,
                    parentIndex = parent,
                    parentName = parent?.let(names::get),
                    childCount = children[index].size,
                    extras = node["extras"]?.toString(),
                    isPart = ownNames[index] != null && parent != null && children[index].isEmpty(),
                )
            }
        }

        private fun positionalPath(
            index: Int,
            ownNames: List<String?>,
            parents: Array<Int?>,
            siblingPosition: IntArray,
        ): String {
            val parts = ArrayDeque<String>()
            var current: Int? = index
            while (current != null) {
                val name = ownNames[current]
                parts.addFirst(name ?: "[${siblingPosition[current]}]")
                if (name != null) break
                current = parents[current]
            }
            return parts.joinToString(">")
        }

        private fun JsonObject.objects(key: String): List<JsonObject> =
            (this[key] as? JsonArray).orEmpty().map { it as JsonObject }

        private fun JsonObject.string(key: String): String? =
            (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

        private fun JsonObject.long(key: String): Long? =
            (this[key] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toLong()

        private fun ByteArray.readInt(offset: Int): Int =
            (this[offset].toInt() and 0xFF) or
                ((this[offset + 1].toInt() and 0xFF) shl 8) or
                ((this[offset + 2].toInt() and 0xFF) shl 16) or
                ((this[offset + 3].toInt() and 0xFF) shl 24)

        private fun ByteArray.writeInt(offset: Int, value: Int) {
            repeat(4) { this[offset + it] = (value shr (8 * it)).toByte() }
        }
    }
}
