package dev.catbit.composegltf

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import kotlin.math.PI

/**
 * Everything about a scene that is not the model itself.
 *
 * It is read once, by [rememberSceneState]. What can change later is in [SceneState], such as
 * [SceneState.projection].
 *
 * ```kotlin
 * val scene = rememberSceneState(
 *     SceneConfig(
 *         backgroundColor = Color(0xFF14181D),
 *         clickHighlight = ClickHighlight(Color.Cyan, enableToggle = true),
 *     ),
 * )
 * ```
 *
 * @property backgroundColor what is behind the model
 * @property camera where the camera starts, and its lens
 * @property lighting the lights, which follow the camera
 * @property postProcessing effects applied to the finished image
 * @property fog fades the model with distance; `null` for none
 * @property clickHighlight selects and highlights the node hit by a tap. `null` leaves taps without
 * any effect besides `onNodeClick`
 * @property selectHighlightColor highlight used by [SceneState.selectNode] when [clickHighlight] is `null`
 */
@Immutable
data class SceneConfig(
    val backgroundColor: Color = Color.Black,
    val camera: CameraConfig = CameraConfig(),
    val lighting: LightingConfig = LightingConfig(),
    val postProcessing: PostProcessingConfig = PostProcessingConfig(),
    val fog: FogConfig? = null,
    val clickHighlight: ClickHighlight? = null,
    val selectHighlightColor: Color = DefaultSelectHighlightColor,
)

/**
 * The camera orbits [initialTarget] at [initialRadius], placed at
 * `target + radius * (sin(phi) cos(theta), cos(phi), sin(phi) sin(theta))`.
 *
 * A `null` [initialRadius] or [initialTarget] frames the whole model, as does a radius that is not
 * above zero.
 *
 * [near] and [far] are widened automatically when the model or the zoom level would otherwise be
 * clipped by them.
 *
 * @property fovDegrees vertical field of view, in degrees
 * @property near distance to the closest thing drawn, in world units
 * @property far distance to the farthest thing drawn, in world units
 * @property initialTheta angle around the vertical axis, in radians. At `0` the camera is on the +X
 * side of the model, and at `PI / 2` in front of it, on the +Z side
 * @property initialPhi angle from the vertical axis, in radians: `0` looks straight down, `PI / 2` from
 * the side
 * @property initialRadius distance to the target, in world units
 * @property initialTarget the point looked at, in world space
 * @property projection the initial value of [SceneState.projection]
 */
@Immutable
data class CameraConfig(
    val fovDegrees: Double = 45.0,
    val near: Double = 0.1,
    val far: Double = 1000.0,
    val initialTheta: Float = 0f,
    val initialPhi: Float = (PI / 4).toFloat(),
    val initialRadius: Float? = null,
    val initialTarget: Triple<Float, Float, Float>? = null,
    val projection: CameraProjection = CameraProjection.Perspective,
)

/**
 * Where the camera currently is, as reported by `onCameraChanged`. See [CameraConfig] for the formula.
 *
 * @property theta angle around the vertical axis, in radians. It is not kept within a turn
 * @property phi angle from the vertical axis, in radians
 * @property radius distance to [target], in world units
 * @property target the point looked at, in world space
 */
@Immutable
data class CameraPose(
    val theta: Float,
    val phi: Float,
    val radius: Float,
    val target: Triple<Float, Float, Float>,
)

/**
 * The lights of a scene, on top of a faint uniform one that keeps unlit faces from being black.
 *
 * @property mainLight the directional light, the only one that can cast shadows
 * @property fillLight softens the side [mainLight] does not reach. It is approximated by the ambient
 * light, and ignores [LightSource.castShadows]. `null` for none
 */
@Immutable
data class LightingConfig(
    val mainLight: LightSource = LightSource(
        color = Color.White,
        intensity = 100_000f,
        direction = Triple(0.5f, -0.5f, 1.0f),
    ),
    val fillLight: LightSource? = LightSource(
        color = Color(red = 0.9f, green = 0.93f, blue = 1f),
        intensity = 30_000f,
        direction = Triple(-0.3f, 0.3f, 1.0f),
    ),
)

/**
 * A directional light attached to the camera: it always lights what the camera is looking at.
 *
 * @property color its color
 * @property intensity in lux. Direct sunlight is around 100,000
 * @property direction where the light travels to, in camera space: +X right, +Y up, +Z into the scene. Its length does not matter
 * @property castShadows whether parts of the model cast shadows on others
 */
@Immutable
data class LightSource(
    val color: Color,
    val intensity: Float,
    val direction: Triple<Float, Float, Float>,
    val castShadows: Boolean = false,
)

/**
 * Effects applied to the finished image.
 *
 * @property bloom makes bright areas glow; `null` for none
 * @property antiAliasing how edges are smoothed
 */
@Immutable
data class PostProcessingConfig(
    val bloom: BloomConfig? = null,
    val antiAliasing: AntiAliasingMode = AntiAliasingMode.FXAA,
)

/**
 * A glow around bright areas.
 *
 * @property strength how much of it is added, from 0 to 1
 * @property threshold any value above zero limits bloom to the brightest areas
 */
@Immutable
data class BloomConfig(
    val strength: Float = 0.2f,
    val threshold: Float = 0.8f,
)

/**
 * Fog between the camera and the model.
 *
 * @property startDistance distance from the camera at which it starts, in world units
 * @property color the color that distant parts fade to. Usually [SceneConfig.backgroundColor]
 * @property density how quickly it gets thicker
 */
@Immutable
data class FogConfig(
    val startDistance: Float,
    val color: Color = Color(red = 0.8f, green = 0.8f, blue = 0.8f),
    val density: Float = 1f,
)

/** How edges are smoothed. */
enum class AntiAliasingMode {
    /** Edges are left jagged. */
    NONE,

    /** Smooths each image by itself. Cheap, and enough for most models. */
    FXAA,

    /** Builds the image up over several frames. Suits thin parts, and draws more frames after each change. */
    TAA,
}

/**
 * What tapping a node does to it, besides calling `onNodeClick`.
 *
 * @property color the highlight. It is mixed with the paint of the node, if it has any, and glows a little.
 * Its alpha is how much it glows
 * @property enableToggle whether tapping the highlighted node again clears the highlight
 */
@Immutable
data class ClickHighlight(
    val color: Color,
    val enableToggle: Boolean = false,
)

/** The default of [SceneConfig.selectHighlightColor]. */
val DefaultSelectHighlightColor = Color(red = 0.2f, green = 0.6f, blue = 1f, alpha = 0.6f)

/**
 * Which gestures the viewer reacts to. A disabled gesture is left for the parent to handle.
 *
 * @property rotate orbiting with one finger or by dragging, and turning by twisting two fingers
 * @property pan moving with two fingers, or by dragging with the secondary button or Shift
 * @property zoom pinching and scrolling
 * @property tap selecting nodes and invoking `onNodeClick` and `onEmptyClick`
 */
@Immutable
data class SceneGestures(
    val rotate: Boolean = true,
    val pan: Boolean = true,
    val zoom: Boolean = true,
    val tap: Boolean = true,
) {
    /** Holds [None]. */
    companion object {
        /** No gestures at all: the viewer is only a picture that code can change. */
        val None = SceneGestures(rotate = false, pan = false, zoom = false, tap = false)
    }
}
