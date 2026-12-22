package dev.catbit.composegltf.internal

import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.unit.IntSize
import dev.catbit.composegltf.CameraConfig
import dev.catbit.composegltf.CameraProjection
import dev.catbit.composegltf.CameraView
import dev.catbit.composegltf.ClipPlane
import kotlin.math.PI
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProjectionTest {

    private val random = Random(7)
    private fun random(from: Float, until: Float) = from + random.nextFloat() * (until - from)
    private val model = Bounds(Vec3(1f, 2f, 3f), Vec3(10f, 4f, 2f))

    private fun camera(projection: CameraProjection = CameraProjection.Perspective) =
        OrbitCamera(CameraConfig(projection = projection)).apply {
            frameModel(model)
            aspect = 1.6f
        }

    private fun OrbitCamera.projected(point: Vec3) = viewpoint().project(point).takeIf { it.isSpecified }?.let { it.x to it.y }

    /** What the GPU does: clip-space coordinates of a point. */
    private fun OrbitCamera.clip(point: Vec3): DoubleArray {
        val offset = point - eye()
        val v = doubleArrayOf(
            (offset dot right()).toDouble(), (offset dot up()).toDouble(), -(offset dot forward()).toDouble(), 1.0,
        )
        val m = projectionOf().toMatrix()
        return DoubleArray(4) { row -> (0..3).sumOf { m[it * 4 + row] * v[it] } }
    }

    @Test
    fun aCutRemovesOneSideOfThePlaneAndNothingElse() {
        var checked = 0
        for (projection in CameraProjection.entries) repeat(300) {
            val camera = camera(projection)
            camera.rotate(random(-3f, 3f), random(-1.5f, 1.5f))
            val normal = Vec3(random(-1f, 1f), random(-1f, 1f), random(-1f, 1f))
            val point = Vec3(random(-9f, 11f), random(-2f, 6f), random(1f, 5f))
            camera.clipPlane = ClipPlane(point.toTriple(), normal.toTriple())
            repeat(50) {
                val vertex = Vec3(random(-9f, 11f), random(-2f, 6f), random(1f, 5f))
                val side = ((vertex - point) dot normal) / normal.length
                val (x, y, z, w) = camera.clip(vertex)
                if (w <= 0 || abs(x) > w || abs(y) > w || abs(side) < 0.05f) return@repeat
                checked++
                assertEquals(side < 0, z in -w..w, "side $side, z/w ${z / w}, $projection")
            }
        }
        assertTrue(checked > 10_000, "$checked")
    }

    @Test
    fun raysLeadBackToTheProjectedPoint() {
        var checked = 0
        for (projection in CameraProjection.entries) for (cut in listOf(null, ClipPlane.above(3f), ClipPlane.below(1f))) {
            val camera = camera(projection).apply { clipPlane = cut }
            // The point that a sample falls on, at some depth.
            val viewport = IntSize(640, 400)
            val ray = camera.rayThroughPick(301, 221, viewport)
            val point = ray(0.004f)
            val (x, y) = camera.projected(point) ?: continue
            checked++
            assertEquals(301f, x * 640, 1f)
            assertEquals(221f, y * 400, 1f)
            val clip = camera.clip(point)
            val depth = ((1 - clip[2] / clip[3]) / 2).toFloat()
            val error = (ray(depth) - point).length
            assertTrue(error < 0.05f, "$projection $cut: off by $error")
        }
        assertTrue(checked >= 4, "only $checked were in sight")
    }

    @Test
    fun whatIsCutOrBehindIsNotProjected() {
        val camera = camera()
        camera.clipPlane = ClipPlane.above(3f)
        assertNull(camera.projected(Vec3(1f, 3.5f, 3f)))
        assertNotNull(camera.projected(Vec3(1f, 2.5f, 3f)))
        assertNull(camera.projected(camera.eye() - camera.forward() * 5f))
    }

    @Test
    fun orthographicSizesDoNotDependOnDistance() {
        val camera = camera(CameraProjection.Orthographic)
        fun height(depth: Float): Float {
            val base = model.center + camera.forward() * depth
            return camera.projected(base)!!.second - camera.projected(base + camera.up())!!.second
        }
        assertEquals(1f, height(8f) / height(-8f), 0.03f)
        // As large as with perspective, where the camera points to.
        val perspective = camera()
        val expected = 0.5f - perspective.projected(model.center + perspective.up())!!.second
        assertEquals(1f, height(0f) / expected, 0.03f)
    }

    @Test
    fun usualViewsLookFromTheirSide() {
        val expected = mapOf(
            CameraView.Front to Vec3(0f, 0f, 1f), CameraView.Back to Vec3(0f, 0f, -1f),
            CameraView.Right to Vec3(1f, 0f, 0f), CameraView.Left to Vec3(-1f, 0f, 0f),
            CameraView.Top to Vec3(0f, 1f, 0f), CameraView.Bottom to Vec3(0f, -1f, 0f),
            CameraView.Isometric to Vec3(0.57735f, 0.57735f, 0.57735f),
        )
        for ((view, direction) in expected) {
            val camera = camera()
            repeat(5) { camera.rotate(2f, 0f) }
            val before = camera.pose.theta
            camera.lookFrom(view)
            camera.step(0)
            camera.step(5_000_000_000)
            assertTrue((camera.forward() + direction).length < 0.02f, "$view: ${camera.forward()}")
            assertTrue(abs(camera.pose.theta - before) <= PI.toFloat() + 0.001f, "$view took the long way")
        }
    }
}
