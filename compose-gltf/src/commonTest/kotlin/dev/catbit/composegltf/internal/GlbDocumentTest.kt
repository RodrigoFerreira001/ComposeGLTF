package dev.catbit.composegltf.internal

import dev.catbit.composegltf.SceneLoadException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class GlbDocumentTest {

    private suspend fun nodes(json: String) = GlbDocument.parse(glb("""{"asset":{"version":"2.0"},"nodes":$json}""")).nodes

    @Test
    fun namesAreKeptCharacterByCharacter() = runTest {
        val names = listOf("GC_EL13.800", "a:b/c[0]", "Peça nº 1 — ação", " spaced ", "2111-359C-4-24-1", "日本 🏗")
        val nodes = nodes(names.joinToString(",", "[", "]") { """{"name":"$it"}""" })
        assertEquals(names, nodes.map { it.name })
        assertTrue(nodes.all { it.hasOwnName })
    }

    @Test
    fun escapedNamesAreDecoded() = runTest {
        assertEquals("a\"b\\é", nodes("""[{"name":"a\"b\\\u00e9"}]""").single().name)
    }

    @Test
    fun duplicateNamesStayDuplicatedButHaveTheirOwnIndex() = runTest {
        val nodes = nodes("""[{"name":"bolt"},{"name":"bolt"}]""")
        assertEquals(listOf("bolt", "bolt"), nodes.map { it.name })
        assertEquals(listOf(0, 1), nodes.map { it.index })
    }

    @Test
    fun unnamedNodesGetAPathFromTheirClosestNamedAncestor() = runTest {
        // The mesh name must not leak into the node, as gltfio does.
        val nodes = nodes("""[{"name":"Armature","children":[1,2]},{"mesh":0},{"children":[3]},{"name":""},{}]""")
        assertEquals(listOf("Armature", "Armature>[0]", "Armature>[1]", "Armature>[1]>[0]", "[1]"), nodes.map { it.name })
        assertEquals(listOf(true, false, false, false, false), nodes.map { it.hasOwnName })
        assertFalse(nodes[1].isPart)
    }

    @Test
    fun partsAreNamedLeavesWithAParent() = runTest {
        val nodes = nodes("""[{"name":"root","children":[1,2]},{"name":"group","children":[3]},{"name":"leaf"},{"name":"deep"},{"name":"alone"}]""")
        assertEquals(listOf("leaf", "deep"), nodes.filter { it.isPart }.map { it.name })
        assertEquals("group", nodes[3].parentName)
        assertEquals(1, nodes[3].parentIndex)
        assertNull(nodes[0].parentName)
        assertEquals(2, nodes[0].childCount)
    }

    @Test
    fun extrasAreExposedAsJson() = runTest {
        assertEquals("""{"weight":1.50}""", nodes("""[{"extras":{"weight":1.50}}]""").single().extras)
    }

    @Test
    fun theEngineSeesIndicesInsteadOfNames() = runTest {
        val binary = ByteArray(8) { it.toByte() }
        val data = glb("""{"asset":{"version":"2.0"},"nodes":[{"name":"é","extras":{"a":1},"mesh":3},{}],"x":0.1000}""", binary)
        val document = GlbDocument.parse(data)
        val file = fileForEngine(document, data)

        assertEquals(0, document.head.size % 4)
        assertContentEquals(binary, file.copyOfRange(file.size - 8, file.size))
        val rewritten = document.head.decodeToString(20)
        val json = Json.parseToJsonElement(rewritten).jsonObject
        assertEquals(listOf("0", "1"), json.getValue("nodes").jsonArray.map { it.jsonObject.getValue("name").jsonPrimitive.content })
        assertEquals("3", json.getValue("nodes").jsonArray[0].jsonObject.getValue("mesh").jsonPrimitive.content)
        assertTrue("0.1000" in rewritten, "numbers must not be reformatted")
        // The rewritten file is itself valid, with the right lengths.
        assertEquals(listOf("0", "1"), GlbDocument.parse(file).nodes.map { it.name })
    }

    @Test
    fun textGltfIsAccepted() = runTest {
        val document = GlbDocument.parse("""{"asset":{"version":"2.0"},"nodes":[{"name":"a"}]}""".encodeToByteArray())
        assertEquals("a", document.nodes.single().name)
        assertEquals(0, document.tailLength)
    }

    @Test
    fun invalidFilesAreRejected() = runTest {
        val valid = glb("""{"asset":{"version":"2.0"}}""", ByteArray(64))
        val invalid = mapOf(
            "empty" to ByteArray(0),
            "garbage" to ByteArray(100) { 7 },
            "html" to "<html></html>".encodeToByteArray(),
            "header only" to valid.copyOf(12),
            "truncated" to valid.copyOf(valid.size - 10),
            "version 1" to valid.copyOf().also { it[4] = 1 },
            "json without asset" to "{}".encodeToByteArray(),
            "bad json" to glb("{"),
            "child out of range" to glb("""{"asset":{},"nodes":[{"children":[5]}]}"""),
            "two parents" to glb("""{"asset":{},"nodes":[{"children":[2]},{"children":[2]},{}]}"""),
            "cycle" to glb("""{"asset":{},"nodes":[{"children":[1]},{"children":[0]}]}"""),
            "external buffer" to glb("""{"asset":{},"buffers":[{"uri":"model.bin"}]}"""),
        )
        invalid.forEach { (case, data) ->
            assertFailsWith<SceneLoadException>(case) { GlbDocument.parse(data) }
        }
    }

    private suspend fun rewritten(data: ByteArray): Pair<JsonObject, ByteArray> {
        val file = fileForEngine(GlbDocument.parse(data), data)
        GlbDocument.parse(file) // It is itself valid, ranges included.
        val jsonLength = (0..3).sumOf { (file[12 + it].toInt() and 0xFF) shl (8 * it) }
        return Json.parseToJsonElement(file.decodeToString(20, 20 + jsonLength)).jsonObject to file.copyOfRange(28 + jsonLength, file.size)
    }

    @Test
    fun webpTexturesReachTheEngineAsPng() = runTest {
        listOf(opaqueWebp, transparentWebp).forEach { webp ->
            val data = texturedQuad(webp)
            val (json, binary) = rewritten(data)
            assertFalse("EXT_texture_webp" in json.toString())
            assertEquals("""["KHR_materials_unlit"]""", json.getValue("extensionsUsed").toString())
            assertFalse("extensionsRequired" in json)
            assertEquals("""[{"source":0}]""", json.getValue("textures").toString())
            assertEquals("""[{"mimeType":"image/png","bufferView":4}]""", json.getValue("images").toString())
            val view = json.getValue("bufferViews").jsonArray[4].jsonObject
            val offset = view.getValue("byteOffset").jsonPrimitive.int
            assertEquals("PNG", binary.decodeToString(offset + 1, offset + 4))
            assertContentEquals(data.copyOfRange(data.size - binaryOf(data), data.size - binaryOf(data) + offset), binary.copyOf(offset))
            assertEquals(0, binary.size % 4)
        }
    }

    private fun binaryOf(data: ByteArray): Int {
        val jsonLength = (0..3).sumOf { (data[12 + it].toInt() and 0xFF) shl (8 * it) }
        return data.size - 28 - jsonLength
    }

    @Test
    fun alternativesToWebpArePreferred() = runTest {
        // Nothing is decoded: the WebP image is garbage.
        val data = texturedQuad(
            ByteArray(16), """{"source":1,"extensions":{"EXT_texture_webp":{"source":0},"other":{}}}""",
            """{"mimeType":"image/webp","bufferView":3},{"mimeType":"image/png","bufferView":3}""",
        )
        val (json, binary) = rewritten(data)
        assertEquals("""[{"source":1,"extensions":{"other":{}}}]""", json.getValue("textures").toString())
        assertEquals(binaryOf(data), binary.size)
    }

    @Test
    fun webpTexturesThatCannotBeConvertedAreRejected() = runTest {
        val invalid = mapOf(
            "garbage" to texturedQuad(ByteArray(64) { 7 }),
            "truncated" to texturedQuad(opaqueWebp.copyOf(20)),
            "embedded as text" to texturedQuad(images = """{"uri":"data:image/webp;base64,AAAA"}"""),
            "missing" to texturedQuad(images = ""),
        )
        invalid.forEach { (case, data) -> assertFailsWith<SceneLoadException>(case) { GlbDocument.parse(data) } }
    }
}
