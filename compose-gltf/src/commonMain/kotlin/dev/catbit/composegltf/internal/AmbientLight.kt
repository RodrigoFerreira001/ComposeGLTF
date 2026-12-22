package dev.catbit.composegltf.internal

import dev.catbit.composegltf.LightingConfig
import kotlin.math.PI
import kotlin.math.sqrt

/** Luminance of the uniform light that keeps unlit faces from being pitch black, in cd/m². */
internal const val AMBIENT_INTENSITY = 7_000f

/**
 * The ambient light plus [LightingConfig.fillLight], as two bands of spherical harmonics relative
 * to [AMBIENT_INTENSITY].
 *
 * The fill light goes here because Filament only supports one directional light per scene, silently
 * ignoring any other. Being so soft, it loses little: `max(0, cos)` becomes `1/4 + cos/2`.
 *
 * Defined in camera space (+X right, +Y up, +Z towards the viewer), and ordered as Filament expects:
 * constant, Y, Z and X terms, each with three linear color components.
 */
internal fun ambientIrradiance(lighting: LightingConfig): FloatArray {
    val coefficients = FloatArray(12)
    repeat(3) { coefficients[it] = 1f }

    val fill = lighting.fillLight ?: return coefficients
    val (x, y, z) = fill.direction
    val length = sqrt(x * x + y * y + z * z)
    if (length == 0f) return coefficients

    // Towards the light, i.e. against its direction, which has +Z going into the scene.
    val terms = floatArrayOf(0.25f, -y / length / 2, z / length / 2, -x / length / 2)
    val strength = fill.intensity / (PI.toFloat() * AMBIENT_INTENSITY)
    val color = fill.color.toLinear()
    terms.forEachIndexed { term, weight ->
        repeat(3) { channel -> coefficients[term * 3 + channel] += weight * strength * color[channel] }
    }
    return coefficients
}
