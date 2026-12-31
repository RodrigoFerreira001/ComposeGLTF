package dev.catbit.composegltf

import androidx.compose.runtime.Immutable
import dev.catbit.composegltf.internal.toVec3

/** How much of a node is shown. */
enum class NodeVisibility {
    /** Drawn as usual. */
    Visible,

    /**
     * Barely there, for context. Taps go through to whatever is behind. While there are nodes like
     * this, taps go through everything else that is transparent as well.
     */
    Ghosted,

    /** Not drawn, and not there for taps either. */
    Hidden,
}

/** How depth is displayed. */
enum class CameraProjection {
    /** What is farther looks smaller, as to the eye. */
    Perspective,

    /** Parallel edges stay parallel and sizes do not depend on distance, as in a drawing. */
    Orthographic,
}

/** A direction to look at the model from. glTF models face [Front], which is +Z. */
enum class CameraView {
    /** From +Z. */
    Front,

    /** From -Z. */
    Back,

    /** From -X. */
    Left,

    /** From +X. */
    Right,

    /** From +Y, with the front of the model at the bottom. */
    Top,

    /** From -Y. */
    Bottom,

    /** From above a corner, equally far from the three axes. */
    Isometric,
}

/**
 * An axis-aligned box in world space.
 *
 * @property min its lowest X, Y and Z
 * @property max its highest X, Y and Z
 */
@Immutable
data class SceneBounds(
    val min: Triple<Float, Float, Float>,
    val max: Triple<Float, Float, Float>,
)

/**
 * Cuts the model along a plane, removing the side that [normal] points to. Solids are not capped:
 * the cut shows their inside.
 *
 * ```kotlin
 * val bounds = scene.modelBounds ?: return
 * scene.clipPlane = ClipPlane.above((bounds.min.second + bounds.max.second) / 2)
 * ```
 *
 * @property point any point of the plane, in world space
 * @property normal the direction of the side that is removed. Its length does not matter, but it cannot
 * be zero
 * @throws IllegalArgumentException if [point] or [normal] are not finite, or [normal] is zero
 */
@Immutable
data class ClipPlane(
    val point: Triple<Float, Float, Float>,
    val normal: Triple<Float, Float, Float>,
) {
    init {
        val length = normal.toVec3().length
        require(length > 0f && length.isFinite()) { "Not a direction: $normal" }
        require(point.toVec3().length.isFinite()) { "Not a position: $point" }
    }

    /** Horizontal cuts, the most usual ones. */
    companion object {
        /** Removes everything above [height], in world units. */
        fun above(height: Float) = ClipPlane(Triple(0f, height, 0f), Triple(0f, 1f, 0f))

        /** Removes everything below [height], in world units. */
        fun below(height: Float) = ClipPlane(Triple(0f, height, 0f), Triple(0f, -1f, 0f))
    }
}
