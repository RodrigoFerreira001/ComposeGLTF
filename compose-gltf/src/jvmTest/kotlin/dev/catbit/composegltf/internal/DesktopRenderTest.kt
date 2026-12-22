package dev.catbit.composegltf.internal

import androidx.compose.ui.graphics.Color
import dev.catbit.composegltf.CameraConfig
import dev.catbit.composegltf.CameraProjection
import dev.catbit.composegltf.ClipPlane
import androidx.compose.ui.unit.IntSize
import dev.catbit.composegltf.SceneConfig
import dev.catbit.composegltf.SceneLoadException
import dev.catbit.composegltf.assumeEngine
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue

/** Drives the real engine, offscreen. Only runs where there is a native library to test. */
class DesktopRenderTest {

    init {
        assumeEngine()
    }

    private val width = 400
    private val height = 200
    private val backend = DesktopRenderBackend(SceneConfig())
    private var time = 0L
    private var pickedDepth = 0f
    private val camera = OrbitCamera(
        CameraConfig(
            initialTheta = PI.toFloat() / 2, initialPhi = PI.toFloat() / 2, initialRadius = 3f,
            initialTarget = Triple(0f, 0f, 0f),
        )
    )

    @AfterTest
    fun tearDown() = backend.dispose()

    private fun load(data: ByteArray): GlbDocument {
        val document = runBlocking { GlbDocument.parse(data) }
        backend.beginLoad(document, data)
        while (!backend.pollLoad()) Thread.sleep(1)
        return document
    }

    /** Draws until the frame showing the current state has been read back. */
    private fun render(): ByteArray {
        repeat(3) {
            time += 16_000_000
            while (!backend.renderFrame(time)) {
                backend.pump()
                Thread.sleep(1)
            }
            while (backend.pump()) Thread.sleep(1)
        }
        return assertNotNull(assertNotNull(backend.image).peekPixels()).buffer.bytes
    }

    private fun pick(x: Int, y: Int): Int? {
        var result: Int? = null
        var isDone = false
        backend.pick(x, y) { node, depth -> result = node; pickedDepth = depth; isDone = true }
        repeat(20) { if (!isDone) render() }
        assertTrue(isDone, "the pick never finished")
        return result
    }

    private fun ByteArray.pixel(x: Int, y: Int) =
        List(4) { this[(y * width + x) * 4 + it].toInt() and 0xFF }

    private fun showQuads() {
        load(twoQuads())
        backend.setSize(width, height)
        camera.frameModel(backend.modelBounds())
        camera.aspect = width / height.toFloat()
        applyCamera()
        backend.setLights(Vec3(0f, 0f, -1f), floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f))
    }

    private fun applyCamera(camera: OrbitCamera = this.camera) = backend.setCamera(
        camera.eye(), camera.pose.target.toVec3(), camera.projectionOf().toMatrix(), camera.near, camera.far,
    )

    private fun capture(): CapturedFrame {
        var frame: CapturedFrame? = null
        repeat(20) {
            if (frame != null) return@repeat
            render()
            backend.capture(time) { frame = it }
            repeat(1000) { if (frame == null && backend.pump()) Thread.sleep(1) }
        }
        return assertNotNull(frame, "never captured")
    }

    @Test
    fun hidesNodesFromViewAndTaps() {
        showQuads()
        backend.setVisible(1, false)
        assertTrue(render().pixel(120, 100)[3] <= 3)
        assertNull(pick(120, 100))
        assertEquals(2, pick(280, 100))
        backend.setVisible(1, true)
        assertEquals(1, pick(120, 100))
    }

    @Test
    fun ghostsAreFaintAndMayLetTapsThrough() {
        showQuads()
        val materials = NodeMaterials(backend)
        materials.setGhosts(setOf(1))
        materials.flush()
        val pixels = render()
        assertTrue(pixels.pixel(120, 100)[3] in 5..120, "${pixels.pixel(120, 100)}")
        assertTrue(pixels.pixel(280, 100)[3] >= 252)
        backend.setTransparentPicking(false)
        assertNull(pick(120, 100))
        backend.setTransparentPicking(true)
        assertEquals(1, pick(120, 100))
    }

    @Test
    fun cutsTheModelWhereThePlaneIs() {
        showQuads()
        for (projection in CameraProjection.entries) {
            camera.projection = projection
            for ((plane, keepsTop) in listOf(ClipPlane.above(0f) to false, ClipPlane.below(0f) to true)) {
                camera.clipPlane = plane
                applyCamera()
                val pixels = render()
                assertEquals(keepsTop, pixels.pixel(120, 70)[3] > 200, "top, $projection, $plane")
                assertEquals(!keepsTop, pixels.pixel(120, 130)[3] > 200, "bottom, $projection, $plane")
                assertEquals(if (keepsTop) 1 else null, pick(120, 70))
            }
        }
    }

    @Test
    fun picksTellThePositionThatWasHit() {
        showQuads()
        for (projection in CameraProjection.entries) for (cut in listOf(null, ClipPlane.above(0.5f))) {
            camera.projection = projection
            camera.clipPlane = cut
            applyCamera()
            val expected = Vec3(-0.7f, 0.3f, 0f)
            val (x, y) = camera.viewpoint().project(expected).let { (x, y) -> (x * width).toInt() to (y * height).toInt() }
            assertEquals(1, pick(x, y))
            val hit = camera.rayThroughPick(x, y, IntSize(width, height))(pickedDepth)
            println("hit: $projection, $cut: $hit")
            assertTrue(abs(hit.z) < 0.005f && (hit - expected).length < 0.03f, "$projection, $cut: $hit")
        }
    }

    @Test
    fun capturesWhatIsDisplayed() {
        showQuads()
        backend.setVisible(2, false)
        val displayed = render()
        val captured = capture()
        assertEquals(width to height, captured.width to captured.height)
        for (y in 0 until height) for (x in 0 until width) assertSamePixels(displayed, captured.rgba, x to y)
    }

    @Test
    fun picksTheNodeUnderThePointer() {
        showQuads()
        assertEquals(1, pick(120, 100))
        assertEquals(2, pick(280, 100))
        // The other primitive of the same node, and the top left origin.
        assertEquals(1, pick(90, 130))
        assertNull(pick(200, 3))
    }

    @Test
    fun paintingANodeLeavesTheOthersAlone() {
        showQuads()
        val before = render()
        assertTrue(before.pixel(200, 3).all { it <= 3 }, "the background must be transparent")
        assertTrue(before.pixel(120, 100)[3] >= 252)

        val materials = NodeMaterials(backend)
        materials.setPaint(1, Color.Red)
        materials.flush()
        val painted = render()
        val (r, g, b) = painted.pixel(120, 100)
        assertTrue(r > 100 && g < r / 2 && b < r / 2, "expected red, got $r $g $b")
        // Both primitives are painted; the node sharing name, mesh and material is not.
        assertSamePixels(painted, painted, from = 120 to 100, to = 90 to 130)
        for (y in 0 until height) for (x in width / 2 until width) assertSamePixels(before, painted, x to y)

        materials.setHighlight(listOf(1), Color.Blue)
        materials.flush()
        assertTrue(render().pixel(120, 100)[2] > b)

        materials.setHighlight(emptyList(), Color.Blue)
        materials.setPaint(1, null)
        materials.flush()
        val restored = render()
        for (y in 0 until height) for (x in 0 until width) assertSamePixels(before, restored, x to y)
    }

    /** Dithering makes the output vary slightly from frame to frame, a little more where OpenGL runs in software. */
    private fun assertSamePixels(a: ByteArray, b: ByteArray, from: Pair<Int, Int>, to: Pair<Int, Int> = from) {
        val expected = a.pixel(from.first, from.second)
        val actual = b.pixel(to.first, to.second)
        assertTrue(expected.zip(actual).all { (x, y) -> abs(x - y) <= 5 }, "$from to $to: expected $expected, got $actual")
    }

    @Test
    fun imagesOutliveTheFrameTheyCameFrom() {
        showQuads()
        repeat(50) {
            val pixels = render()
            assertTrue(pixels.pixel(200, 3).all { it <= 3 })
            assertTrue(pixels.pixel(120, 100)[3] >= 252)
        }
    }

    @Test
    fun knowsWhereNodesAre() {
        showQuads()
        val bounds = assertNotNull(backend.nodeBounds(2))
        assertEquals(1f, bounds.center.x, 0.001f)
        assertEquals(0.8f, bounds.halfExtent.x, 0.001f)
        assertNull(backend.nodeBounds(3))
        assertEquals(0, backend.primitiveCount(0))
        assertEquals(1.8f, backend.modelBounds().halfExtent.x, 0.001f)
    }

    @Test
    fun rejectsFilesTheEngineCannotRead() {
        val data = glb("""{"asset":{"version":"2.0"},"nodes":[{"mesh":7}],"meshes":3}""")
        assertFailsWith<SceneLoadException> {
            val document = runBlocking { GlbDocument.parse(data) }
            backend.beginLoad(document, data)
        }
        backend.unloadModel()
        showQuads()
        assertNotEquals(0, render().pixel(120, 100)[3])
    }

    @Test
    fun rendersTheRealModel() {
        val file = File(System.getProperty("composegltf.testModel"))
        val data = file.readBytes()

        val started = System.nanoTime()
        val document = load(data)
        println("load: ${(System.nanoTime() - started) / 1_000_000} ms")

        assertEquals(918, document.nodes.size)
        val parts = document.nodes.filter { it.isPart }
        assertEquals(899, parts.size)
        // Every mesh node must have reached the engine under its own index.
        assertTrue(parts.all { backend.primitiveCount(it.index) > 0 })

        val camera = OrbitCamera(SceneConfig().camera)
        camera.frameModel(backend.modelBounds())
        camera.aspect = width / height.toFloat()
        backend.setSize(width, height)
        applyCamera(camera)
        val before = render()
        assertTrue((0 until width * height).any { before[it * 4 + 3].toInt() != 0 }, "nothing was drawn")

        val materials = NodeMaterials(backend)
        val colors = listOf(Color.Red, Color.Green, Color.Yellow, Color.Blue)
        materials.setPaints(parts.associate { it.index to colors[it.index % 4] })
        val paintStarted = System.nanoTime()
        materials.flush()
        println("paint ${parts.size}: ${(System.nanoTime() - paintStarted) / 1_000_000.0} ms, ${materials.variantCount} materials")
        assertTrue(materials.variantCount <= 28) // Seven materials in four colors, however many parts there are.
        assertTrue(!before.contentEquals(render()))

        // Borrowing the material of another model has to work with real geometry.
        materials.setGhosts(parts.drop(1).mapTo(HashSet()) { it.index })
        val ghostStarted = System.nanoTime()
        materials.flush()
        println("ghost ${parts.size - 1}: ${(System.nanoTime() - ghostStarted) / 1_000_000.0} ms, ${materials.variantCount} materials")
        val ghosted = render()
        fun opaque(pixels: ByteArray) = (0 until width * height).count { pixels[it * 4 + 3].toInt() and 0xFF > 250 }
        assertTrue(opaque(ghosted) < opaque(before) / 2, "${opaque(ghosted)} of ${opaque(before)}")
    }

    @Test
    fun reloadingDoesNotAccumulateMemory() {
        assumeTrue("Windows" !in System.getProperty("os.name"))
        val file = File(System.getProperty("composegltf.testModel"))
        val data = file.readBytes()
        backend.setSize(width, height)
        val footprints = List(10) {
            load(data)
            applyCamera(OrbitCamera(SceneConfig().camera).apply { frameModel(backend.modelBounds()) })
            render()
            backend.unloadModel()
            render()
            footprintMegabytes()
        }
        println("footprint after each reload (MB): $footprints")
        // The first rounds fill caches; from there on it has to stay flat.
        assertTrue(footprints.last() - footprints[4] < 60, "memory keeps growing: $footprints")
    }

    /** What the system charges the process for. On macOS, that includes GPU memory. */
    private fun footprintMegabytes(): Int {
        System.gc()
        if (System.getProperty("os.name") == "Linux") {
            val line = File("/proc/self/status").readLines().first { it.startsWith("VmRSS") }
            return line.filter(Char::isDigit).toInt() / 1024
        }
        val pid = ProcessHandle.current().pid().toString()
        val output = ProcessBuilder("footprint", "-p", pid, "-f", "bytes").redirectErrorStream(true).start()
            .inputStream.bufferedReader().readText()
        val bytes = Regex("""Footprint: (\d+) B""").find(output) ?: error("unexpected output: $output")
        return (bytes.groupValues[1].toLong() / (1 shl 20)).toInt()
    }

    @Test
    fun showsWebpTextures() {
        load(texturedQuad())
        backend.setSize(width, height)
        camera.frameModel(backend.modelBounds())
        camera.aspect = 2f
        applyCamera()
        val image = render()
        val (left, right) = image.pixel(170, 100) to image.pixel(230, 100)
        assertTrue(left[0] > 150 && left[2] < 80, "left: $left")
        assertTrue(right[2] > 150 && right[0] < 80, "right: $right")
    }

    @Test
    fun convertingWebpKeepsColorsUnderTransparentPixels() {
        val image = ImageIO.read(assertNotNull(webpToPng(transparentWebp, 0, transparentWebp.size)).inputStream())
        fun assertPixel(x: Int, vararg argb: Int) = argb.forEachIndexed { i, expected ->
            val actual = image.getRGB(x, 4) shr (24 - 8 * i) and 0xFF
            assertTrue(abs(expected - actual) <= 3, "channel $i at $x: $actual instead of $expected")
        }
        assertPixel(4, 0, 200, 100, 50)
        assertPixel(28, 128, 0, 0, 255)
    }
}
