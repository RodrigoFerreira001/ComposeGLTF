package dev.catbit.composegltf

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import kotlin.math.PI

/** Everything about a scene that is not the model itself. */
@Immutable
data class SceneConfig(
    val backgroundColor: Color = Color.Black,
    val camera: CameraConfig = CameraConfig(),
    val lighting: LightingConfig = LightingConfig(),
    val postProcessing: PostProcessingConfig = PostProcessingConfig(),
    val fog: FogConfig? = null,
    /** Highlights the node hit by a tap. `null` leaves taps without any visual effect. */
    val clickHighlight: ClickHighlight? = null,
    /** Highlight used by [SceneState.selectNode] when [clickHighlight] is `null`. */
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

/** Where the camera currently is. See [CameraConfig] for the meaning of each value. */
@Immutable
data class CameraPose(
    val theta: Float,
    val phi: Float,
    val radius: Float,
    val target: Triple<Float, Float, Float>,
)

@Immutable
data class LightingConfig(
    val mainLight: LightSource = LightSource(
        color = Color.White,
        intensity = 100_000f,
        direction = Triple(0.5f, -0.5f, 1.0f),
    ),
    /** Softens the side [mainLight] does not reach. It never casts shadows. */
    val fillLight: LightSource? = LightSource(
        color = Color(red = 0.9f, green = 0.93f, blue = 1f),
        intensity = 30_000f,
        direction = Triple(-0.3f, 0.3f, 1.0f),
    ),
)

/**
 * A directional light attached to the camera: it always lights what the camera is looking at.
 *
 * @param intensity in lux
 * @param direction where the light travels to, in camera space: +X right, +Y up, +Z into the scene
 */
@Immutable
data class LightSource(
    val color: Color,
    val intensity: Float,
    val direction: Triple<Float, Float, Float>,
    val castShadows: Boolean = false,
)

@Immutable
data class PostProcessingConfig(
    val bloom: BloomConfig? = null,
    val antiAliasing: AntiAliasingMode = AntiAliasingMode.FXAA,
)

/** @param threshold any value above zero limits bloom to the brightest areas */
@Immutable
data class BloomConfig(
    val strength: Float = 0.2f,
    val threshold: Float = 0.8f,
)

@Immutable
data class FogConfig(
    val startDistance: Float,
    val color: Color = Color(red = 0.8f, green = 0.8f, blue = 0.8f),
    val density: Float = 1f,
)

enum class AntiAliasingMode { NONE, FXAA, TAA }

/** @param enableToggle whether tapping the highlighted node again clears the highlight */
@Immutable
data class ClickHighlight(
    val color: Color,
    val enableToggle: Boolean = false,
)

val DefaultSelectHighlightColor = Color(red = 0.2f, green = 0.6f, blue = 1f, alpha = 0.6f)

/** Which gestures the viewer reacts to. A disabled gesture is left for the parent to handle. */
@Immutable
data class SceneGestures(
    val rotate: Boolean = true,
    val pan: Boolean = true,
    val zoom: Boolean = true,
    val tap: Boolean = true,
) {
    companion object {
        val None = SceneGestures(rotate = false, pan = false, zoom = false, tap = false)
    }
}
