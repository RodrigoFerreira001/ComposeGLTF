package dev.catbit.composegltf.internal

import dev.catbit.composegltf.CameraConfig
import dev.catbit.composegltf.CameraView
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OrbitCameraTest {

    private val model = Bounds(Vec3(1f, 2f, 3f), Vec3(10f, 4f, 2f))
    private fun camera(config: CameraConfig = CameraConfig()) = OrbitCamera(config).apply { frameModel(model) }
    private fun assertNear(expected: Float, actual: Float) =
        assertTrue(abs(expected - actual) < 0.001f, "expected $expected, got $actual")

    @Test
    fun framesTheModel() {
        val camera = camera()
        assertEquals(Triple(1f, 2f, 3f), camera.pose.target)
        assertTrue(camera.fill(model) in 0.7f..1f)
    }

    /** How far from the center of the viewport the box reaches: at 1, it touches an edge. */
    private fun OrbitCamera.fill(bounds: Bounds): Float {
        val tanY = tan(PI / 8).toFloat()
        return (0 until 8).maxOf { corner ->
            fun side(bit: Int) = if (corner and bit == 0) -1f else 1f
            val half = bounds.halfExtent
            val point = bounds.center + Vec3(half.x * side(1), half.y * side(2), half.z * side(4)) - eye()
            val depth = point dot forward()
            if (depth <= 0f) Float.MAX_VALUE else max(abs(point dot right()) / aspect, abs(point dot up())) / depth / tanY
        }
    }

    @Test
    fun framesModelsOfAnyShapeFromAnySide() {
        val shapes = listOf(Vec3(1f, 1f, 1f), Vec3(10f, 1f, 1f), Vec3(1f, 10f, 1f), Vec3(5f, 5f, 0f), Vec3(0.01f, 0.01f, 0.01f))
        for (shape in shapes) for (shapeOfViewport in listOf(0.4f, 1f, 2.2f)) for (theta in listOf(0f, 1f, 2f, 4f)) {
            val bounds = Bounds(Vec3(3f, -2f, 1f), shape)
            val camera = OrbitCamera(CameraConfig(initialTheta = theta))
            camera.frameModel(bounds)
            camera.aspect = shapeOfViewport
            assertTrue(camera.fill(bounds) in 0.3f..1f, "$shape at $theta in $shapeOfViewport: ${camera.fill(bounds)}")
            for (view in CameraView.entries) {
                camera.lookFrom(view)
                camera.step(0); camera.step(1_000_000_000)
                assertTrue(camera.fill(bounds) <= 1f, "$shape from $view in $shapeOfViewport: ${camera.fill(bounds)}")
            }
        }
    }

    @Test
    fun framingFollowsPortraitViewportsUntilTheCameraMoves() {
        val camera = camera(CameraConfig(initialTheta = PI.toFloat() / 2)) // Facing the widest side.
        val wide = camera.pose.radius
        camera.aspect = 0.5f
        val narrow = camera.pose.radius
        assertTrue(narrow > wide)
        camera.rotate(0.1f, 0f)
        camera.aspect = 1f
        assertEquals(narrow, camera.pose.radius)
    }

    @Test
    fun aConfiguredPoseIsRespected() {
        val camera = camera(CameraConfig(initialTheta = 1f, initialPhi = 2f, initialRadius = 7f, initialTarget = Triple(4f, 5f, 6f)))
        camera.aspect = 0.5f
        assertEquals(7f, camera.pose.radius)
        assertEquals(Triple(4f, 5f, 6f), camera.pose.target)
    }

    @Test
    fun eyeFollowsTheDocumentedConvention() {
        val camera = camera(CameraConfig(initialTheta = 0f, initialPhi = PI.toFloat() / 2, initialRadius = 5f, initialTarget = Triple(0f, 0f, 0f)))
        val eye = camera.eye()
        assertNear(5f, eye.x); assertNear(0f, eye.y); assertNear(0f, eye.z)
    }

    @Test
    fun neverFlipsOverThePoles() {
        val camera = camera()
        repeat(20) { camera.rotate(0f, 1f) }
        assertTrue(camera.pose.phi > 0f)
        repeat(40) { camera.rotate(0f, -1f) }
        assertTrue(camera.pose.phi < PI.toFloat())
    }

    @Test
    fun panningAFullViewportMovesTheTargetByWhatIsVisible() {
        val camera = camera(CameraConfig(fovDegrees = 90.0, initialPhi = PI.toFloat() / 2, initialRadius = 10f, initialTarget = Triple(0f, 0f, 0f)))
        camera.pan(0f, 1f)
        assertNear(20f, camera.pose.target.second)
    }

    @Test
    fun resetAnimatesBackAndStops() {
        val camera = camera()
        val initial = camera.pose
        camera.rotate(0.3f, 0.1f)
        camera.zoom(2f)
        camera.reset()
        assertTrue(camera.step(0))
        assertTrue(camera.step(100_000_000))
        assertTrue(camera.isAnimating)
        camera.step(1_000_000_000)
        assertEquals(initial, camera.pose)
        assertFalse(camera.isAnimating)
        assertFalse(camera.step(1_100_000_000))
    }

    @Test
    fun userInputInterruptsAnimations() {
        val camera = camera()
        camera.focusOn(Bounds(Vec3(9f, 9f, 9f), Vec3(1f, 1f, 1f)))
        camera.zoom(1.1f)
        assertFalse(camera.isAnimating)
    }

    @Test
    fun clippingPlanesAlwaysContainTheModel() {
        val camera = OrbitCamera(CameraConfig()).apply { frameModel(Bounds(Vec3(0f, 0f, 0f), Vec3(5000f, 5000f, 5000f))) }
        assertTrue(camera.far > 12_500 + 5000)
        repeat(100) { camera.zoom(2f) }
        assertTrue(camera.near < camera.pose.radius)
    }
}
