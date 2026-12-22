package dev.catbit.composegltf.internal

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.lerp

/**
 * Applies paint and highlight to nodes.
 *
 * Callers only describe how nodes should look; [flush] works out what actually changed and touches
 * nothing else. Clearing and repainting thousands of nodes between two frames is therefore cheap,
 * and never visible.
 *
 * Nodes that look the same share one material instance, released when its last user is gone. A model
 * with thousands of painted nodes needs as many instances as it has colors.
 */
internal class NodeMaterials(private val backend: RenderBackend) {

    private data class Look(val paint: Color?, val highlight: Color?, val isGhost: Boolean) {

        /**
         * A highlight takes over the color of the node, mixed with its paint so that this can still
         * be told apart. Emission alone, being added to the lit surface, is lost on light materials.
         */
        val baseColor: FloatArray?
            get() = when {
                isGhost -> (paint ?: GhostColor).copy(alpha = GHOST_ALPHA).toLinear()
                highlight == null -> paint?.toLinear()
                paint == null -> highlight.copy(alpha = 1f).toLinear()
                else -> lerp(paint, highlight.copy(alpha = paint.alpha), HIGHLIGHT_TINT).toLinear()
            }

        val emissive: FloatArray?
            get() = highlight?.toLinear()?.let { (r, g, b, a) ->
                floatArrayOf(r, g, b).also { rgb -> rgb.indices.forEach { rgb[it] *= a * HIGHLIGHT_GLOW } }
            }
    }

    private data class VariantKey(val original: Int, val look: Look)

    private class Variant(val material: Int, var users: Int)

    private val paints = HashMap<Int, Color>()
    private val highlights = HashMap<Int, Color>()
    private var ghosts: Set<Int> = emptySet()

    private val dirty = HashSet<Int>()
    private val applied = HashMap<Int, Look>()
    private val originals = HashMap<Int, IntArray>()
    private val variants = HashMap<VariantKey, Variant>()
    private val ghostMaterial by lazy(LazyThreadSafetyMode.NONE) { backend.ghostMaterial() }

    val variantCount get() = variants.size

    fun setPaints(colors: Map<Int, Color>) {
        dirty += paints.keys
        dirty += colors.keys
        paints.clear()
        paints += colors
    }

    fun setPaint(node: Int, color: Color?) {
        if (color == null) paints -= node else paints[node] = color
        dirty += node
    }

    fun setHighlight(nodes: Collection<Int>, color: Color) {
        dirty += highlights.keys
        highlights.clear()
        nodes.forEach { highlights[it] = color }
        dirty += nodes
    }

    /** Ghosts exactly these nodes. A highlighted node is never drawn as a ghost. */
    fun setGhosts(nodes: Set<Int>) {
        dirty += ghosts - nodes
        dirty += nodes - ghosts
        ghosts = nodes
    }

    /** Applies the pending changes, returning whether any node looks different. */
    fun flush(): Boolean {
        var changed = false
        dirty.forEach { node ->
            val old = applied[node] ?: Unchanged
            val new = highlights[node].let { Look(paints[node], it, isGhost = it == null && node in ghosts) }
            if (old != new) {
                apply(node, old, new)
                changed = true
            }
        }
        dirty.clear()
        return changed
    }

    private fun apply(node: Int, old: Look, new: Look) {
        val nodeOriginals = originals.getOrPut(node) {
            IntArray(backend.primitiveCount(node)) { backend.materialAt(node, it) }
        }
        nodeOriginals.forEachIndexed { primitive, original ->
            backend.setMaterialAt(node, primitive, acquire(original, new))
            release(original, old)
        }
        if (new == Unchanged) {
            applied -= node
            originals -= node
        } else {
            applied[node] = new
        }
    }

    private fun acquire(original: Int, look: Look): Int {
        if (look == Unchanged) return original
        val key = keyOf(original, look)
        val variant = variants.getOrPut(key) {
            Variant(
                material = backend.createMaterial(
                    original = key.original,
                    baseColor = look.baseColor,
                    emissive = look.emissive,
                ),
                users = 0,
            )
        }
        variant.users++
        return variant.material
    }

    private fun keyOf(original: Int, look: Look) =
        VariantKey(if (look.isGhost) ghostMaterial else original, look)

    private fun release(original: Int, look: Look) {
        if (look == Unchanged) return
        val key = keyOf(original, look)
        val variant = variants.getValue(key)
        if (--variant.users == 0) {
            variants -= key
            backend.destroyMaterial(variant.material)
        }
    }

    private companion object {
        val Unchanged = Look(paint = null, highlight = null, isGhost = false)

        val GhostColor = Color(0xFFB0BEC5)
        const val GHOST_ALPHA = 0.07f

        const val HIGHLIGHT_TINT = 0.6f
        const val HIGHLIGHT_GLOW = 0.35f
    }
}

internal fun Color.toLinear(): FloatArray =
    convert(ColorSpaces.LinearSrgb).let { floatArrayOf(it.red, it.green, it.blue, it.alpha) }
