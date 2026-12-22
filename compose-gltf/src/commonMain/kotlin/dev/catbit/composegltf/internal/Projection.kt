package dev.catbit.composegltf.internal

import kotlin.math.abs
import kotlin.math.max

/**
 * A perspective projection whose near or far plane may be tilted to cut the model.
 *
 * Tilting a frustum plane clips in hardware, with any material and on any platform, unlike shaders
 * of our own. Only depth is affected: the projected position stays the same. If the camera is on the
 * side to be removed, the cut takes the place of the near plane; otherwise, that of the far one.
 *
 * Works in camera space (+X right, +Y up, -Z forward), where the point at depth `t` of the pixel with
 * slopes `(x, y)` is `t * (x, y, -1)`.
 */
internal class Projection(
    private val tanX: Double,
    private val tanY: Double,
    near: Double,
    far: Double,
    cut: Cut? = null,
) {
    /** Keeps `normal · v + distance >= 0`. Its [distance] is thus the signed one to the camera. */
    class Cut(val x: Double, val y: Double, val z: Double, val distance: Double)

    // Clip-space z as a function of a point: the only row that a cut changes.
    private val a: Double
    private val b: Double
    private val c: Double
    private val d: Double

    init {
        if (cut == null) {
            a = 0.0
            b = 0.0
            c = (far + near) / (near - far)
            d = 2 * far * near / (near - far)
        } else {
            // How fast points get into the kept side per unit of depth, at the fastest corner.
            val fastest = abs(cut.x) * tanX + abs(cut.y) * tanY - cut.z
            if (cut.distance > 0) {
                // z = w on the cut. The scale is as large as it can be with z >= -w from `near` on.
                val scale = 2 / (cut.distance / near + max(fastest, 0.0))
                a = -scale * cut.x
                b = -scale * cut.y
                c = -1 - scale * cut.z
                d = -scale * cut.distance
            } else {
                // z = -w on the cut. The scale is as large as it can be with z <= w at any depth.
                val scale = if (fastest > 0) 2 / fastest else 1.0
                a = scale * cut.x
                b = scale * cut.y
                c = 1 + scale * cut.z
                d = scale * cut.distance
            }
        }
    }

    /** Column by column, in OpenGL's convention. */
    fun toMatrix() = doubleArrayOf(
        1 / tanX, 0.0, a, 0.0,
        0.0, 1 / tanY, b, 0.0,
        0.0, 0.0, c, -1.0,
        0.0, 0.0, d, 0.0,
    )

    /**
     * The point of the surface drawn at a position in -1..1, in camera space.
     *
     * @param depth from the depth buffer, where Filament has 1 for the near plane and 0 for the far
     */
    fun unproject(x: Double, y: Double, depth: Double): Vec3 {
        val slopeX = x * tanX
        val slopeY = y * tanY
        val t = d / ((1 - 2 * depth) - (a * slopeX + b * slopeY - c))
        return Vec3((slopeX * t).toFloat(), (slopeY * t).toFloat(), (-t).toFloat())
    }
}
