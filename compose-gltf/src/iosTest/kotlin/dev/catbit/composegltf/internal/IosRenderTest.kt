@file:OptIn(ExperimentalForeignApi::class)

package dev.catbit.composegltf.internal

import androidx.compose.ui.graphics.Color
import dev.catbit.composegltf.CameraConfig
import dev.catbit.composegltf.ClipPlane
import dev.catbit.composegltf.SceneConfig
import kotlin.math.PI
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.runBlocking
import platform.CoreGraphics.CGSizeMake
import platform.Metal.MTLCreateSystemDefaultDevice
import platform.QuartzCore.CAMetalLayer
import platform.posix.usleep

/**
 * Drives the real engine, on a layer that is not on any screen.
 *
 * Gradle runs tests on a simulator that is not booted, which has no GPU: there, these pass without
 * testing anything. Run them with `-Psceneview.iosDevice=<UDID of a booted simulator>`.
 */
class IosRenderTest {

    private val hasGpu = MTLCreateSystemDefaultDevice() != null
    private val backend by lazy { IosRenderBackend(SceneConfig()) }
    private var time = 0L
    private val camera = OrbitCamera(
        CameraConfig(
            initialTheta = PI.toFloat() / 2, initialPhi = PI.toFloat() / 2, initialRadius = 3f,
            initialTarget = Triple(0f, 0f, 0f),
        )
    )

    private fun applyCamera() = backend.setCamera(
        camera.eye(), camera.pose.target.toVec3(), camera.projectionOf().toMatrix(), camera.near, camera.far,
    )

    @AfterTest
    fun tearDown() {
        if (hasGpu) backend.dispose()
    }

    private fun showQuads(data: ByteArray = twoQuads()) {
        backend.beginLoad(runBlocking { GlbDocument.parse(data) }, data)
        while (!backend.pollLoad()) usleep(1000u)
        val layer = CAMetalLayer().apply {
            opaque = false
            drawableSize = CGSizeMake(400.0, 200.0)
        }
        backend.setLayer(layer)
        backend.setSize(400, 200)
        camera.frameModel(backend.modelBounds())
        camera.aspect = 2f
        applyCamera()
        backend.setLights(Vec3(0f, 0f, -1f), floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f))
    }

    private fun pick(x: Int, y: Int): Int? {
        var result: Int? = null
        var isDone = false
        backend.pick(x, y) { node, _ -> result = node; isDone = true }
        // The first frames on a simulator wait for shaders to be compiled.
        var frames = 0
        while (!isDone && frames++ < 1000) {
            time += 16_000_000
            backend.renderFrame(time)
            backend.pump()
            usleep(16_000u)
        }
        println("pick($x, $y): $result after $frames frames")
        assertTrue(isDone, "the pick never finished")
        return result
    }

    @Test
    fun picksTheNodeUnderThePointer() {
        if (!hasGpu) return println("skipped: no GPU")
        showQuads()
        assertEquals(1, pick(120, 100))
        assertEquals(2, pick(280, 100))
        assertNull(pick(200, 3))
    }

    @Test
    fun hidesGhostsAndCuts() {
        if (!hasGpu) return println("skipped: no GPU")
        showQuads()
        backend.setVisible(1, false)
        assertNull(pick(120, 100))
        backend.setVisible(1, true)

        val materials = NodeMaterials(backend)
        materials.setGhosts(setOf(1))
        materials.flush()
        backend.setTransparentPicking(false)
        assertNull(pick(120, 100))
        assertEquals(2, pick(280, 100))
        materials.setGhosts(emptySet())
        materials.flush()

        camera.clipPlane = ClipPlane.above(0f)
        applyCamera()
        assertNull(pick(120, 70))
        assertEquals(1, pick(120, 130))
    }

    private fun capture(): CapturedFrame {
        var frame: CapturedFrame? = null
        var isWaiting = false
        repeat(500) {
            if (frame != null) return@repeat
            time += 16_000_000
            if (!isWaiting) isWaiting = backend.capture(time) { frame = it }
            backend.pump()
            usleep(16_000u)
        }
        return assertNotNull(frame, "never captured")
    }

    @Test
    fun showsWebpTextures() {
        if (!hasGpu) return println("skipped: no GPU")
        showQuads(texturedQuad())
        val rgba = capture().rgba
        fun pixel(x: Int, y: Int) = List(4) { rgba[(y * 400 + x) * 4 + it].toInt() and 0xFF }
        val (left, right) = pixel(170, 100) to pixel(230, 100)
        assertTrue(left[0] > 150 && left[2] < 80, "left: $left")
        assertTrue(right[2] > 150 && right[0] < 80, "right: $right")
    }

    @Test
    fun capturesTheModel() {
        if (!hasGpu) return println("skipped: no GPU")
        showQuads()
        val captured = capture()
        fun alpha(x: Int, y: Int) = captured.rgba[(y * 400 + x) * 4 + 3].toInt() and 0xFF
        assertTrue(alpha(120, 100) > 250)
        assertTrue(alpha(200, 3) < 5)
        assertEquals(400, runBlocking { captured.toImage(Color.Red) }.width)
    }

    @Test
    fun paintsAndRestoresMaterials() {
        if (!hasGpu) return println("skipped: no GPU")
        showQuads()
        val original = backend.materialAt(1, 0)
        val materials = NodeMaterials(backend)
        materials.setPaint(1, Color.Red)
        materials.setHighlight(listOf(1), Color.Blue)
        assertTrue(materials.flush())
        assertEquals(1, pick(120, 100))
        materials.setPaint(1, null)
        materials.setHighlight(emptyList(), Color.Blue)
        materials.flush()
        assertEquals(original, backend.materialAt(1, 0))
        assertEquals(0, materials.variantCount)
    }

    @Test
    fun followsItsLayerAndModel() {
        if (!hasGpu) return println("skipped: no GPU")
        showQuads()
        assertNotNull(backend.nodeBounds(2))
        backend.setLayer(null)
        assertFalse(backend.hasSurface)
        backend.unloadModel()
        assertNull(backend.nodeBounds(2))
        showQuads()
        assertEquals(2, pick(280, 100))
    }
}
