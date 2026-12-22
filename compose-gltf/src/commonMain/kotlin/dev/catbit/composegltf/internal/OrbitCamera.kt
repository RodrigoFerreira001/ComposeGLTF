package dev.catbit.composegltf.internal

import dev.catbit.composegltf.CameraConfig
import androidx.compose.ui.unit.IntSize
import dev.catbit.composegltf.CameraPose
import dev.catbit.composegltf.CameraProjection
import dev.catbit.composegltf.CameraView
import dev.catbit.composegltf.ClipPlane
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

internal data class Vec3(val x: Float, val y: Float, val z: Float) {
    operator fun plus(o: Vec3) = Vec3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: Vec3) = Vec3(x - o.x, y - o.y, z - o.z)
    operator fun times(s: Float) = Vec3(x * s, y * s, z * s)
    infix fun dot(o: Vec3) = x * o.x + y * o.y + z * o.z
    val length get() = sqrt(this dot this)
    fun toTriple() = Triple(x, y, z)
    fun lerp(to: Vec3, t: Float) = Vec3(x + (to.x - x) * t, y + (to.y - y) * t, z + (to.z - z) * t)
}

/** An axis-aligned box in world space. */
internal data class Bounds(val center: Vec3, val halfExtent: Vec3) {
    val min get() = center - halfExtent
    val max get() = center + halfExtent
    val maxHalfExtent get() = max(halfExtent.x, max(halfExtent.y, halfExtent.z))

    /** Not the case of a model without geometry, nor of one with broken transforms. */
    val isValid get() = (center dot center).isFinite() && (halfExtent dot halfExtent).isFinite() &&
        halfExtent.x >= 0 && halfExtent.y >= 0 && halfExtent.z >= 0
}

internal fun Triple<Float, Float, Float>.toVec3() = Vec3(first, second, third)

/** The smallest box around all of these. */
internal fun List<Bounds>.union(): Bounds? = reduceOrNull { a, b ->
    val low = Vec3(min(a.min.x, b.min.x), min(a.min.y, b.min.y), min(a.min.z, b.min.z))
    val high = Vec3(max(a.max.x, b.max.x), max(a.max.y, b.max.y), max(a.max.z, b.max.z))
    Bounds(center = (low + high) * 0.5f, halfExtent = (high - low) * 0.5f)
}

/** Orbit camera math. Knows nothing about the engine, and only moves when told to. */
internal class OrbitCamera(private val config: CameraConfig) {

    private class Animation(val from: CameraPose, val to: CameraPose, var startNanos: Long? = null)

    private var modelBounds = EmptyBounds
    private var animation: Animation? = null
    // Until something moves the camera, the initial framing keeps following the viewport's shape.
    private var followsInitialPose = true

    /** Width over height. */
    var aspect = 1f
        set(value) {
            field = value
            if (followsInitialPose) pose = initialPose()
        }

    var pose: CameraPose = initialPose()
        private set

    val isAnimating get() = animation != null

    /** @param bounds `null` if there is nothing to see */
    fun frameModel(bounds: Bounds?) {
        modelBounds = when {
            bounds == null -> EmptyBounds
            // A single point. Distances to it cannot be proportional to its size.
            bounds.maxHalfExtent <= 0f -> bounds.copy(halfExtent = EmptyBounds.halfExtent)
            else -> bounds
        }
        animation = null
        followsInitialPose = true
        pose = initialPose()
    }

    /** Drag deltas as fractions of the viewport's height. */
    fun rotate(dx: Float, dy: Float) = move {
        copy(
            theta = theta + 2 * PI.toFloat() * dx,
            phi = (phi - 2 * PI.toFloat() * dy).coerceIn(MIN_PHI, PI.toFloat() - MIN_PHI),
        )
    }

    fun turn(radians: Float) = move { copy(theta = theta + radians) }

    /** Drag deltas as fractions of the viewport's height. The target follows the finger exactly. */
    fun pan(dx: Float, dy: Float) = move {
        val viewportHeight = 2 * radius * tan(config.fovDegrees * PI / 360).toFloat()
        val offset = right() * (-dx * viewportHeight) + up() * (dy * viewportHeight)
        copy(target = (target.toVec3() + offset).toTriple())
    }

    /** [scale] above 1 moves closer. */
    fun zoom(scale: Float) = move {
        val reference = modelBounds.maxHalfExtent
        copy(radius = (radius / scale).coerceIn(reference * 0.0005f, reference * 25f))
    }

    fun focusOn(bounds: Bounds) = animateTo(
        pose.copy(
            radius = max(fittingRadius(bounds, pose.theta, pose.phi), modelBounds.maxHalfExtent * 0.001f),
            target = bounds.center.toTriple(),
        )
    )

    /** Frames the whole model, turning the shortest way around. */
    fun lookFrom(view: CameraView) {
        val halfPi = PI.toFloat() / 2
        val (theta, phi) = when (view) {
            CameraView.Front -> halfPi to halfPi
            CameraView.Back -> -halfPi to halfPi
            CameraView.Right -> 0f to halfPi
            CameraView.Left -> 2 * halfPi to halfPi
            CameraView.Top -> halfPi to MIN_PHI
            CameraView.Bottom -> halfPi to PI.toFloat() - MIN_PHI
            CameraView.Isometric -> halfPi / 2 to ISOMETRIC_PHI
        }
        val turns = ((theta - pose.theta) / (4 * halfPi)).roundToInt()
        animateTo(CameraPose(theta - turns * 4 * halfPi, phi, fittingRadius(modelBounds, theta, phi), modelBounds.center.toTriple()))
    }

    fun reset() {
        animateTo(initialPose())
    }

    /** Advances the animation, returning whether the pose changed. */
    fun step(frameTimeNanos: Long): Boolean {
        val running = animation ?: return false
        val start = running.startNanos ?: frameTimeNanos.also { running.startNanos = it }
        val t = ((frameTimeNanos - start).toFloat() / ANIMATION_NANOS).coerceIn(0f, 1f)
        val eased = if (t < 0.5f) 2 * t * t else 1 - (2 - 2 * t) * (2 - 2 * t) / 2
        pose = if (t >= 1f) running.to else CameraPose(
            theta = lerp(running.from.theta, running.to.theta, eased),
            phi = lerp(running.from.phi, running.to.phi, eased),
            radius = lerp(running.from.radius, running.to.radius, eased),
            target = running.from.target.toVec3().lerp(running.to.target.toVec3(), eased).toTriple(),
        )
        if (t >= 1f) animation = null
        return true
    }

    // The camera's axes in world space.
    fun forward() = forward(pose.theta, pose.phi)
    fun right() = right(pose.theta)
    fun up() = up(pose.theta, pose.phi)

    private fun forward(theta: Float, phi: Float) = Vec3(-sin(phi) * cos(theta), -cos(phi), -sin(phi) * sin(theta))
    private fun right(theta: Float) = Vec3(sin(theta), 0f, -cos(theta))
    private fun up(theta: Float, phi: Float) = Vec3(-cos(theta) * cos(phi), sin(phi), -sin(theta) * cos(phi))

    fun eye(): Vec3 = pose.target.toVec3() - forward() * distance

    var projection = config.projection

    var clipPlane: ClipPlane? = null

    /**
     * An orthographic camera is a telephoto one, far enough for perspective to be imperceptible. Unlike
     * a real one, it goes through the same math, cuts included.
     */
    private val tanHalfFov: Double
        get() = tan(PI / 360 * if (projection == CameraProjection.Orthographic) TELEPHOTO_FOV else config.fovDegrees)

    /** What the pose's radius becomes in order to show as much with [tanHalfFov]. */
    private val distance: Float
        get() = (pose.radius * tan(PI / 360 * config.fovDegrees) / tanHalfFov).toFloat()

    val near: Double
        get() = when (projection) {
            CameraProjection.Perspective -> min(config.near, pose.radius * 0.01)
            CameraProjection.Orthographic -> max(distance * 0.01, distanceToModel - modelBounds.maxHalfExtent * 2.0)
        }

    val far: Double
        get() {
            val modelEnd = distanceToModel + modelBounds.maxHalfExtent * 2.0
            return if (projection == CameraProjection.Perspective) max(config.far, modelEnd) else modelEnd
        }

    private val distanceToModel get() = (eye() - modelBounds.center).length

    fun projectionOf() =
        Projection(tanX = tanHalfFov * aspect, tanY = tanHalfFov, near, far, clipPlane?.toCut())

    private fun ClipPlane.toCut(): Projection.Cut {
        val kept = normal.toVec3().let { it * (-1 / it.length) }
        // Depth would lose all of its precision with the camera right on the plane.
        val margin = modelBounds.maxHalfExtent * 0.0005f
        val signed = kept dot (eye() - point.toVec3())
        return Projection.Cut(
            x = (kept dot right()).toDouble(),
            y = (kept dot up()).toDouble(),
            z = -(kept dot forward()).toDouble(),
            distance = (if (signed > 0) max(signed, margin) else min(signed, -margin)).toDouble(),
        )
    }

    fun viewpoint() = Viewpoint(
        eye(), right(), up(), forward(), near.toFloat(), tanHalfFov.toFloat(), aspect, clipPlane,
    )

    /**
     * A function from the depth that a pick reports to the point that was hit.
     *
     * Filament draws what picks read at half the resolution. With a cut, depth varies so much from one
     * pixel to the next that the point has to be the one that was sampled, not the one asked for.
     */
    fun rayThroughPick(pixelX: Int, pixelY: Int, viewport: IntSize): (depth: Float) -> Vec3 {
        fun sample(pixel: Int, size: Int) = (pixel / 2 + 0.5f) / ((size + 1) / 2)
        val x = sample(pixelX, viewport.width)
        val y = 1 - sample(viewport.height - 1 - pixelY, viewport.height)
        val projection = projectionOf()
        val (eye, right, up) = Triple(eye(), right(), up())
        val forward = forward()
        return { depth ->
            val local = projection.unproject(2.0 * x - 1, 1 - 2.0 * y, depth.toDouble())
            eye + right * local.x + up * local.y - forward * local.z
        }
    }

    private fun initialPose() = CameraPose(
        theta = config.initialTheta,
        phi = config.initialPhi,
        radius = config.initialRadius?.takeIf { it > 0f && it.isFinite() } ?: fittingRadius(modelBounds, config.initialTheta, config.initialPhi),
        target = config.initialTarget ?: modelBounds.center.toTriple(),
    )

    /** How close the camera can get, looking from these angles, with every corner still in view. */
    private fun fittingRadius(bounds: Bounds, theta: Float, phi: Float): Float {
        val tanY = tan(config.fovDegrees * PI / 360).toFloat()
        val tanX = tanY * aspect
        val (forward, right, up) = Triple(forward(theta, phi), right(theta), up(theta, phi))
        val half = bounds.halfExtent
        var radius = 0f
        for (corner in 0 until 8) {
            fun side(bit: Int) = if (corner and bit == 0) -1f else 1f
            val point = Vec3(half.x * side(1), half.y * side(2), half.z * side(4))
            radius = max(radius, max(abs(point dot right) / tanX, abs(point dot up) / tanY) - (point dot forward))
        }
        // Something flat seen from its edge would otherwise end up right in front of the camera.
        return max(radius * FRAMING_MARGIN, bounds.maxHalfExtent * 1.5f)
    }

    private inline fun move(change: CameraPose.() -> CameraPose) {
        animation = null
        followsInitialPose = false
        pose = pose.change()
    }

    private fun animateTo(target: CameraPose) {
        followsInitialPose = false
        animation = Animation(from = pose, to = target)
    }

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

    private companion object {
        val EmptyBounds = Bounds(Vec3(0f, 0f, 0f), Vec3(1f, 1f, 1f))

        const val FRAMING_MARGIN = 1.1f
        const val MIN_PHI = 0.01f
        const val ISOMETRIC_PHI = 0.9553166f // Equally far from the three axes.
        const val TELEPHOTO_FOV = 2.0
        const val ANIMATION_NANOS = 350_000_000f
    }
}
