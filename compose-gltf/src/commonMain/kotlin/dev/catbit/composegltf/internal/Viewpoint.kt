package dev.catbit.composegltf.internal

import androidx.compose.ui.geometry.Offset
import dev.catbit.composegltf.ClipPlane

/** Where the camera was in one frame. Tells where any number of points show up in it. */
internal class Viewpoint(
    private val eye: Vec3,
    private val right: Vec3,
    private val up: Vec3,
    private val forward: Vec3,
    private val near: Float,
    private val tanHalfFov: Float,
    private val aspect: Float,
    clipPlane: ClipPlane?,
) {
    private val cutNormal = clipPlane?.normal?.toVec3()
    private val cutPoint = clipPlane?.point?.toVec3()

    /** As fractions of the viewport, or [Offset.Unspecified] if it is behind the camera or cut. */
    fun project(point: Vec3): Offset {
        if (cutNormal != null && cutPoint != null && (cutNormal dot (point - cutPoint)) > 0) return Offset.Unspecified
        val offset = point - eye
        val depth = offset dot forward
        if (!(depth > near)) return Offset.Unspecified
        val halfHeight = depth * tanHalfFov
        val x = 0.5f + (offset dot right) / (halfHeight * aspect) / 2
        val y = 0.5f - (offset dot up) / halfHeight / 2
        return if (x.isFinite() && y.isFinite()) Offset(x, y) else Offset.Unspecified
    }
}
