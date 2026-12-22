package dev.catbit.composegltf

import androidx.compose.runtime.Immutable
import dev.catbit.composegltf.internal.toVec3

enum class NodeVisibility {
    Visible,

    /**
     * Barely there, for context. Taps go through to whatever is behind. While there are nodes like
     * this, taps go through everything else that is transparent as well.
     */
    Ghosted,
    Hidden,
}

enum class CameraProjection {
    Perspective,

    /** Parallel edges stay parallel and sizes do not depend on distance, as in a drawing. */
    Orthographic,
}

/** A direction to look at the model from. glTF models face [Front], which is +Z. */
enum class CameraView { Front, Back, Left, Right, Top, Bottom, Isometric }

/** An axis-aligned box in world space. */
@Immutable
data class SceneBounds(
    val min: Triple<Float, Float, Float>,
    val max: Triple<Float, Float, Float>,
)

/**
 * Cuts the model along a plane, removing the side that [normal] points to. Solids are not capped:
 * the cut shows their inside.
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

    companion object {
        /** Removes everything above [height], in world units. */
        fun above(height: Float) = ClipPlane(Triple(0f, height, 0f), Triple(0f, 1f, 0f))

        /** Removes everything below [height], in world units. */
        fun below(height: Float) = ClipPlane(Triple(0f, height, 0f), Triple(0f, -1f, 0f))
    }
}
