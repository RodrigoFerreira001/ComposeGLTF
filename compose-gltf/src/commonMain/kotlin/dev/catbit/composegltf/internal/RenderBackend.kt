package dev.catbit.composegltf.internal

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntSize
import dev.catbit.composegltf.SceneConfig

/**
 * The few Filament operations the viewer is made of. Every decision is taken by [SceneController];
 * implementations only translate calls, so that all platforms behave the same.
 *
 * All calls happen on the UI thread. Nodes are glTF node indices, and materials are handles handed
 * out by [materialAt] and [createMaterial], valid until the model is unloaded.
 */
internal interface RenderBackend {

    /** Whether there is anything to draw to. */
    val hasSurface: Boolean

    /**
     * Starts loading [document], parsed from [data]. Neither is used after this
     * returns.
     *
     * @throws dev.catbit.composegltf.SceneLoadException
     */
    fun beginLoad(document: GlbDocument, data: ByteArray)

    /** Advances the load, returning whether it is complete. */
    fun pollLoad(): Boolean

    /** Releases the model and its materials. Does nothing without a model. */
    fun unloadModel()

    fun modelBounds(): Bounds

    /** `null` for nodes without geometry of their own. */
    fun nodeBounds(node: Int): Bounds?

    fun primitiveCount(node: Int): Int

    fun materialAt(node: Int, primitive: Int): Int

    fun setMaterialAt(node: Int, primitive: Int, material: Int)

    /** Clones [original], replacing its base color (linear RGBA) and emission (linear RGB). */
    fun createMaterial(original: Int, baseColor: FloatArray?, emissive: FloatArray?): Int

    fun destroyMaterial(material: Int)

    /** The material of [ghostModel], to be cloned. */
    fun ghostMaterial(): Int

    fun setVisible(node: Int, isVisible: Boolean)

    /** Whether taps hit transparent nodes, or go through them. */
    fun setTransparentPicking(isEnabled: Boolean)

    /** @param projection column by column, in OpenGL's convention */
    fun setCamera(eye: Vec3, target: Vec3, projection: DoubleArray, near: Double, far: Double)

    /** @param cameraAxes the camera's right, up and backward axes, one after the other: a rotation from
     * camera to world space, applied to [ambientIrradiance] */
    fun setLights(mainDirection: Vec3, cameraAxes: FloatArray)

    /**
     * Requests the node under a viewport pixel, with the origin at the top left, and its depth, which
     * goes from 1 at the near plane to 0 at the far one. The answer, with no node when nothing is
     * there, needs a few more frames to arrive.
     */
    fun pick(x: Int, y: Int, onResult: (node: Int?, depth: Float) -> Unit)

    /** Draws a frame. Returns `false` if the engine skipped it, and it has to be tried again. */
    fun renderFrame(frameTimeNanos: Long): Boolean

    /**
     * Draws a frame to be read back, which is not necessarily displayed. Returns `false` if the engine
     * skipped it. The answer may need [pump] to be called for a while.
     */
    fun capture(frameTimeNanos: Long, onResult: (CapturedFrame) -> Unit): Boolean

    /**
     * Finishes work left by previous frames, without drawing. Returns whether some is still pending.
     */
    fun pump(): Boolean = false

    fun dispose()
}

internal expect suspend fun createRenderBackend(config: SceneConfig): RenderBackend

/** Puts the controller's frames on screen, and tells it about the size of the viewport. */
/** GPUs refuse larger textures. Beyond this, the scene is drawn smaller and stretched. */
internal fun IntSize.limited(): IntSize {
    val excess = maxOf(width, height) / MAX_SURFACE_SIZE
    return if (excess <= 1) this
    else IntSize((width / excess).toInt().coerceAtLeast(1), (height / excess).toInt().coerceAtLeast(1))
}

private const val MAX_SURFACE_SIZE = 8192f

@Composable
internal expect fun SceneSurface(controller: SceneController, modifier: Modifier)
