package dev.catbit.composegltf

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import dev.catbit.composegltf.internal.SceneController
import dev.catbit.composegltf.internal.glb
import dev.catbit.composegltf.internal.twoQuads
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Uses nobody would call reasonable, with the real engine: a mistake here takes the whole process down. */
@OptIn(ExperimentalTestApi::class)
class EngineStressTest {

    init {
        assumeEngine()
    }

    private lateinit var scene: SceneState
    private lateinit var scope: CoroutineScope
    private var size by mutableStateOf(DpSize(300.dp, 200.dp))
    private var isShown by mutableStateOf(true)
    private var clicks = 0

    private fun stress(body: ComposeUiTest.() -> Unit) = runComposeUiTest {
        setContent {
            scope = rememberCoroutineScope()
            scene = rememberSceneState(SceneConfig(clickHighlight = ClickHighlight(Color.White)))
            Box(Modifier.size(size)) {
                if (isShown) SceneView(scene, Modifier.size(size), onNodeClick = { _, _ -> clicks++ }, onEmptyClick = { clicks++ }) {
                    scene.nodes.take(30).forEach { Box(Modifier.anchorToNode(it.name).size(3.dp)) }
                }
            }
        }
        body()
    }

    private fun ComposeUiTest.load(data: ByteArray): SceneLoadState {
        val job = runOnUiThread { scope.launch { scene.load(data) } }
        waitUntil(timeoutMillis = 10_000) { job.isCompleted }
        return scene.loadState
    }

    private fun ComposeUiTest.capture(): ImageBitmap {
        var image: ImageBitmap? = null
        val job = runOnUiThread { scope.launch { image = scene.captureImage() } }
        waitUntil(timeoutMillis = 10_000) { job.isCompleted }
        return assertNotNull(image)
    }

    private fun ComposeUiTest.useEverything() {
        val names = scene.nodes.map { it.name }
        val steps = listOf<SceneState.() -> Unit>(
            { paintNodes(names.associateWith { Color.Red }) },
            { selectNodes(names) },
            { ghostUnselected = true; selectNodes(names.take(1)) },
            { isolateNodes(names.take(1)) },
            { setNodesVisibility(names, NodeVisibility.Hidden) },
            { resetVisibility(); ghostUnselected = false; clearSelection() },
            { projection = CameraProjection.Orthographic },
            { lookFrom(CameraView.Top) },
            { clipPlane = modelBounds?.let { ClipPlane.above((it.min.second + it.max.second) / 2) } },
            { (this as SceneController).tap(0.5f, 0.5f) },
            { clipPlane = null; projection = CameraProjection.Perspective; resetCamera(); resetAllPaintings() },
        )
        steps.forEach { step -> runOnUiThread { scene.step() }; waitForIdle() }
        capture()
    }

    private fun quads(transform: String = "") = quadsWith(""""name":"group",""", """"name":"group",$transform""")

    private fun quadsWith(old: String, new: String): ByteArray {
        val original = twoQuads()
        val jsonSize = original[12].toInt().and(0xFF) + (original[13].toInt().and(0xFF) shl 8)
        val json = original.decodeToString(20, 20 + jsonSize).trimEnd()
        check(old in json)
        return glb(json.replace(old, new), original.copyOfRange(20 + jsonSize + 8, original.size))
    }

    @Test
    fun survivesOddModels() = stress {
        val models = mapOf(
            "nothing at all" to glb("""{"asset":{"version":"2.0"}}"""),
            "an empty scene" to glb("""{"asset":{"version":"2.0"},"scene":0,"scenes":[{}]}"""),
            "nodes without geometry" to glb("""{"asset":{"version":"2.0"},"scene":0,"scenes":[{"nodes":[0]}],"nodes":[{"name":"a","children":[1]},{}]}"""),
            "no scene" to quadsWith(""""scene":0,"scenes":[{"nodes":[0]}],""", ""),
            "squashed to a point" to quads(""""scale":[0,0,0],"""),
            "flat" to quads(""""scale":[1,0,1],"""),
            "mirrored" to quads(""""scale":[-1,1,1],"""),
            "microscopic" to quads(""""scale":[1e-6,1e-6,1e-6],"""),
            "astronomic" to quads(""""scale":[1e8,1e8,1e8],"""),
            "far away" to quads(""""translation":[1e7,-1e7,1e7],"""),
            "beyond what a float can hold" to quads(""""scale":[1e30,1e30,1e30],"""),
            "500 levels deep" to glb(
                """{"asset":{"version":"2.0"},"scene":0,"scenes":[{"nodes":[0]}],"nodes":[""" +
                    (0 until 500).joinToString(",") { if (it < 499) """{"children":[${it + 1}]}""" else """{"name":"leaf"}""" } + "]}"
            ),
            "unlit" to quadsWith("\"pbrMetallicRoughness\"", "\"extensions\":{\"KHR_materials_unlit\":{}},\"pbrMetallicRoughness\""),
            "transparent" to quadsWith("\"pbrMetallicRoughness\"", "\"alphaMode\":\"BLEND\",\"pbrMetallicRoughness\""),
            "masked" to quadsWith("\"pbrMetallicRoughness\"", "\"alphaMode\":\"MASK\",\"pbrMetallicRoughness\""),
            "without materials" to quadsWith(",\"material\":0", ""),
            "without positions" to quadsWith("\"POSITION\":0,", ""),
            "without normals" to quadsWith(",\"NORMAL\":1", ""),
            "lines" to quadsWith("\"indices\":2", "\"mode\":1,\"indices\":2"),
            "not a model" to ByteArray(1000) { it.toByte() },
            "empty file" to ByteArray(0),
        )
        models.forEach { (what, data) ->
            val state = load(data)
            println("stress: $what: ${if (state is SceneLoadState.Failed) "refused, ${state.error.message}" else "$state, ${scene.modelBounds}"}")
            useEverything()
        }
        assertEquals(SceneLoadState.Loaded, load(quads()))
        runOnUiThread { scene.lookFrom(CameraView.Front) }
        assertTrue(capture().toPixelMap().run { (0 until width).any { this[it, height / 2].green > 0.2f } })
    }

    /** Damages the description of a model at random. Whatever the parser lets through reaches native code. */
    @Test
    fun survivesDamagedFiles() = stress {
        val random = Random(7)
        val original = quads()
        val jsonSize = original[12].toInt().and(0xFF) + (original[13].toInt().and(0xFF) shl 8)
        var loaded = 0
        repeat(400) {
            val data = original.copyOf()
            repeat(1 + random.nextInt(3)) {
                val digits = (20 until 20 + jsonSize).filter { i -> data[i].toInt().toChar().isDigit() }
                if (random.nextInt(4) > 0) data[digits.random(random)] = ('0' + random.nextInt(10)).code.toByte()
                else data[20 + random.nextInt(data.size - 20)] = random.nextInt(256).toByte()
            }
            if (load(if (random.nextInt(10) == 0) data.copyOf(random.nextInt(data.size)) else data) == SceneLoadState.Loaded) {
                loaded++
                runOnUiThread { scene.selectNodes(scene.nodes.map { it.name }) }
                waitForIdle()
            }
        }
        println("stress: damaged files: $loaded of 400 still loaded")
        assertEquals(SceneLoadState.Loaded, load(original))
    }

    @Test
    fun survivesAnyOrderOfCalls() = stress {
        val random = Random(99)
        load(twoQuads())
        val names = listOf("group", "same", "empty", "unknown")
        repeat(600) {
            runOnUiThread {
                val some = names.shuffled(random).take(random.nextInt(3))
                when (random.nextInt(18)) {
                    0 -> scope.launch { scene.load(if (random.nextInt(4) == 0) byteArrayOf(9) else twoQuads()) }
                    1 -> isShown = !isShown
                    2 -> size = DpSize((1 + random.nextInt(500)).dp, (1 + random.nextInt(500)).dp)
                    3 -> scope.launch { scene.captureImage() }
                    4 -> scope.launch { scene.captureImage() }.also { job -> scope.launch { job.cancel() } }
                    5 -> scene.ghostUnselected = !scene.ghostUnselected
                    6 -> scene.selectNodes(some)
                    7 -> scene.setNodesVisibility(some, NodeVisibility.entries.random(random))
                    8 -> scene.isolateNodes(some, NodeVisibility.entries.random(random))
                    9 -> scene.resetVisibility()
                    10 -> scene.paintNodes(some.associateWith { Color(random.nextInt()) })
                    11 -> scene.lookFrom(CameraView.entries.random(random))
                    12 -> scene.projection = CameraProjection.entries.random(random)
                    13 -> scene.clipPlane = ClipPlane(
                        Triple(random.nextFloat() - 0.5f, random.nextFloat() - 0.5f, 0f),
                        Triple(random.nextFloat() - 0.5f, random.nextFloat() - 0.5f, random.nextFloat() - 0.5f),
                    ).takeIf { random.nextBoolean() }
                    else -> repeat(3) { (scene as SceneController).tap(random.nextFloat(), random.nextFloat()) }
                }
            }
            if (random.nextInt(3) == 0) waitForIdle()
        }
        runOnUiThread { isShown = true; size = DpSize(300.dp, 200.dp); scene.clipPlane = null; scene.resetVisibility() }
        load(quads())
        runOnUiThread { scene.lookFrom(CameraView.Front) }
        waitForIdle()
        assertTrue(capture().toPixelMap().run { (0 until width).any { this[it, height / 2].green > 0.2f } })
    }

    @Test
    fun survivesAbsurdSizes() = stress {
        load(twoQuads())
        for (extreme in listOf(DpSize(1.dp, 1.dp), DpSize(1.dp, 900.dp), DpSize(0.dp, 0.dp), DpSize(20_000.dp, 3.dp), DpSize(300.dp, 200.dp))) {
            runOnUiThread { size = extreme; (scene as SceneController).tap(0.9f, 0.9f) }
            waitForIdle()
        }
        assertEquals(300 to 200, capture().run { width to height })
    }

    @Test
    fun answersEveryTapAndCapture() = stress {
        load(twoQuads())
        waitForIdle()
        clicks = 0
        val images = mutableListOf<ImageBitmap?>()
        val jobs = runOnUiThread {
            repeat(500) { (scene as SceneController).tap(it / 500f, 0.5f) }
            List(50) { scope.launch { images += scene.captureImage() } }
        }
        waitUntil(timeoutMillis = 20_000) { clicks == 500 && jobs.all { it.isCompleted } }
        assertEquals(50, images.filterNotNull().size)
    }
}
