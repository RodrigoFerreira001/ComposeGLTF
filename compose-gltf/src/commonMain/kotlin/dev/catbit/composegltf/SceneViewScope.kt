package dev.catbit.composegltf

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isUnspecified
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import dev.catbit.composegltf.internal.SceneController
import dev.catbit.composegltf.internal.Vec3
import dev.catbit.composegltf.internal.toVec3
import kotlin.math.roundToInt

/**
 * Content on top of a [SceneView]. Besides being aligned as in a `Box`, it can follow the model.
 *
 * Anchored content is not displayed while its anchor is behind the camera or cut by a clip plane. It
 * is displayed even if other parts of the model are in front of the anchor.
 *
 * In both modifiers, `alignment` is the spot of the content that sits on the anchor: `BottomCenter`
 * suits a pin, for instance. Place them first in the chain, before sizes and click handlers.
 */
interface SceneViewScope : BoxScope {

    /**
     * Follows the center of a node, or of all the nodes sharing [name], while any is visible.
     *
     * @param name a [SceneNode.name]
     * @param alignment the spot of the content that sits on the anchor
     */
    fun Modifier.anchorToNode(name: String, alignment: Alignment = Alignment.Center): Modifier

    /**
     * Follows a position in world space, such as the one `onNodeClick` reports.
     *
     * @param position X, Y and Z
     * @param alignment the spot of the content that sits on the anchor
     */
    fun Modifier.anchorToPosition(
        position: Triple<Float, Float, Float>,
        alignment: Alignment = Alignment.Center,
    ): Modifier
}

internal class SceneViewScopeImpl(
    private val controller: SceneController,
    box: BoxScope,
) : SceneViewScope, BoxScope by box {

    override fun Modifier.anchorToNode(name: String, alignment: Alignment) =
        anchor(alignment) { controller.anchorOf(name) }

    override fun Modifier.anchorToPosition(position: Triple<Float, Float, Float>, alignment: Alignment) =
        anchor(alignment) { position.toVec3() }

    // As large as the viewer, so that content can be tapped wherever it is placed. The camera is only read
    // on placement: following it takes neither composition nor measurement.
    private fun Modifier.anchor(alignment: Alignment, position: () -> Vec3?) = layout { measurable, constraints ->
        val placeable = measurable.measure(Constraints())
        val (width, height) = constraints.maxWidth to constraints.maxHeight
        val pinned = alignment.align(IntSize.Zero, IntSize(placeable.width, placeable.height), layoutDirection)
        layout(width, height) {
            val spot = position()?.let(controller::project) ?: Offset.Unspecified
            if (spot.isUnspecified) return@layout
            val x = (spot.x * width).coerceIn(-MAX_DISTANCE, MAX_DISTANCE).roundToInt()
            val y = (spot.y * height).coerceIn(-MAX_DISTANCE, MAX_DISTANCE).roundToInt()
            placeable.place(IntOffset(x, y) - pinned)
        }
    }

    private companion object {
        /** In pixels. What is almost beside the camera would otherwise end up at any distance. */
        const val MAX_DISTANCE = 100_000f
    }
}
