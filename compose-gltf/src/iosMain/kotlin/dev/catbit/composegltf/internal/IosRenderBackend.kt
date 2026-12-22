@file:OptIn(ExperimentalForeignApi::class)

package dev.catbit.composegltf.internal

import cnames.structs.SvScene
import dev.catbit.composegltf.AntiAliasingMode
import dev.catbit.composegltf.SceneConfig
import dev.catbit.composegltf.SceneLoadException
import dev.catbit.composegltf.bridge.SvConfig
import dev.catbit.composegltf.bridge.sv_acquire_capture
import dev.catbit.composegltf.bridge.sv_capture
import dev.catbit.composegltf.bridge.sv_create
import dev.catbit.composegltf.bridge.sv_create_material
import dev.catbit.composegltf.bridge.sv_destroy
import dev.catbit.composegltf.bridge.sv_destroy_material
import dev.catbit.composegltf.bridge.sv_ghost_material
import dev.catbit.composegltf.bridge.sv_has_surface
import dev.catbit.composegltf.bridge.sv_load_allocate
import dev.catbit.composegltf.bridge.sv_load_commit
import dev.catbit.composegltf.bridge.sv_load_ghost
import dev.catbit.composegltf.bridge.sv_load_poll
import dev.catbit.composegltf.bridge.sv_material_at
import dev.catbit.composegltf.bridge.sv_model_bounds
import dev.catbit.composegltf.bridge.sv_node_bounds
import dev.catbit.composegltf.bridge.sv_pick
import dev.catbit.composegltf.bridge.sv_primitive_count
import dev.catbit.composegltf.bridge.sv_pump
import dev.catbit.composegltf.bridge.sv_release_capture
import dev.catbit.composegltf.bridge.sv_render
import dev.catbit.composegltf.bridge.sv_resize
import dev.catbit.composegltf.bridge.sv_set_camera
import dev.catbit.composegltf.bridge.sv_set_layer
import dev.catbit.composegltf.bridge.sv_set_lights
import dev.catbit.composegltf.bridge.sv_set_material_at
import dev.catbit.composegltf.bridge.sv_set_transparent_picking
import dev.catbit.composegltf.bridge.sv_set_visible
import dev.catbit.composegltf.bridge.sv_take_pick
import dev.catbit.composegltf.bridge.sv_unload
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.COpaque
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.FloatVar
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.cValuesOf
import kotlinx.cinterop.get
import kotlinx.cinterop.interpretCPointer
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.objcPtr
import kotlinx.cinterop.plus
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.refTo
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.set
import kotlinx.cinterop.toCValues
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.QuartzCore.CAMetalLayer
import platform.posix.memcpy

/** Filament behind native/scene_bridge.h, drawing to a [CAMetalLayer]. */
internal class IosRenderBackend(config: SceneConfig) : RenderBackend {

    private val scene: CPointer<SvScene> = createScene(config)
        ?: throw SceneLoadException("Filament could not start on this device")
    private val pendingPicks = ArrayDeque<(Int?, Float) -> Unit>()
    private var pendingCapture: ((CapturedFrame) -> Unit)? = null
    private var isDisposed = false

    init {
        val ghost = ghostModel()
        check(sv_load_ghost(scene, ghost.asUByteArray().refTo(0), ghost.size))
    }

    // Filament does not retain it.
    private var layer: CAMetalLayer? = null

    override val hasSurface get() = sv_has_surface(scene)

    /** Starts drawing to [layer], or stops. */
    fun setLayer(layer: CAMetalLayer?) {
        if (isDisposed) return
        sv_set_layer(scene, layer?.let { interpretCPointer<COpaque>(it.objcPtr()) })
        this.layer = layer
    }

    fun setSize(width: Int, height: Int) {
        if (!isDisposed) sv_resize(scene, width, height)
    }

    override fun beginLoad(document: GlbDocument, data: ByteArray) {
        val file = sv_load_allocate(scene, document.size.toLong())?.reinterpret<ByteVar>()
            ?: throw SceneLoadException("Not enough memory for the model")
        document.forEachPart(data) { position, bytes, offset, length ->
            if (length > 0) bytes.usePinned { memcpy(file + position, it.addressOf(offset), length.convert()) }
        }
        if (!sv_load_commit(scene, document.nodes.size)) {
            throw SceneLoadException("Filament could not read the model")
        }
    }

    override fun pollLoad() = sv_load_poll(scene)

    override fun unloadModel() = sv_unload(scene)

    override fun modelBounds() = memScoped {
        val out = allocArray<FloatVar>(6)
        sv_model_bounds(scene, out)
        out.toBounds()
    }

    override fun nodeBounds(node: Int) = memScoped {
        val out = allocArray<FloatVar>(6)
        if (sv_node_bounds(scene, node, out)) out.toBounds() else null
    }

    override fun primitiveCount(node: Int) = sv_primitive_count(scene, node)

    override fun materialAt(node: Int, primitive: Int) = sv_material_at(scene, node, primitive)

    override fun setMaterialAt(node: Int, primitive: Int, material: Int) =
        sv_set_material_at(scene, node, primitive, material)

    override fun createMaterial(original: Int, baseColor: FloatArray?, emissive: FloatArray?) =
        sv_create_material(scene, original, baseColor?.toCValues(), emissive?.toCValues())

    override fun destroyMaterial(material: Int) = sv_destroy_material(scene, material)

    override fun ghostMaterial() = sv_ghost_material(scene)

    override fun setVisible(node: Int, isVisible: Boolean) = sv_set_visible(scene, node, isVisible)

    override fun setTransparentPicking(isEnabled: Boolean) = sv_set_transparent_picking(scene, isEnabled)

    override fun setCamera(eye: Vec3, target: Vec3, projection: DoubleArray, near: Double, far: Double) = sv_set_camera(
        scene, cValuesOf(eye.x, eye.y, eye.z), cValuesOf(target.x, target.y, target.z), projection.toCValues(),
        near, far,
    )

    override fun setLights(mainDirection: Vec3, cameraAxes: FloatArray) = sv_set_lights(
        scene, cValuesOf(mainDirection.x, mainDirection.y, mainDirection.z), cameraAxes.toCValues(),
    )

    override fun pick(x: Int, y: Int, onResult: (Int?, Float) -> Unit) {
        pendingPicks += onResult
        sv_pick(scene, x, y)
    }

    override fun renderFrame(frameTimeNanos: Long) = sv_render(scene, frameTimeNanos)

    override fun capture(frameTimeNanos: Long, onResult: (CapturedFrame) -> Unit): Boolean {
        if (!sv_capture(scene)) return false
        pendingCapture = onResult
        return true
    }

    override fun pump(): Boolean {
        if (pendingPicks.isEmpty() && pendingCapture == null) return false
        sv_pump(scene)
        deliverPicks()
        deliverCapture()
        return pendingPicks.isNotEmpty() || pendingCapture != null
    }

    private fun deliverCapture() {
        val onResult = pendingCapture ?: return
        val frame = memScoped {
            val width = alloc<IntVar>()
            val height = alloc<IntVar>()
            val pixels = sv_acquire_capture(scene, width.ptr, height.ptr) ?: return
            CapturedFrame(width.value, height.value, pixels.readBytes(width.value * height.value * 4))
        }
        sv_release_capture(scene)
        pendingCapture = null
        onResult(frame)
    }

    private fun deliverPicks() {
        memScoped {
            val node = alloc<IntVar>()
            val depth = alloc<FloatVar>()
            while (pendingPicks.isNotEmpty() && sv_take_pick(scene, node.ptr, depth.ptr)) {
                pendingPicks.removeFirst()(node.value.takeIf { it >= 0 }, depth.value)
            }
        }
    }

    override fun dispose() {
        isDisposed = true
        pendingPicks.clear()
        sv_destroy(scene)
        layer = null
    }

    private fun CPointer<FloatVar>.toBounds() =
        Bounds(center = Vec3(this[0], this[1], this[2]), halfExtent = Vec3(this[3], this[4], this[5]))
}

private fun createScene(config: SceneConfig): CPointer<SvScene>? = memScoped {
    fun FloatArray.copyTo(target: CPointer<FloatVar>, size: Int = this.size) =
        repeat(size) { target[it] = this[it] }

    val native = alloc<SvConfig>()
    val main = config.lighting.mainLight
    main.color.toLinear().copyTo(native.mainColor, size = 3)
    native.mainIntensity = main.intensity
    native.mainCastsShadows = main.castShadows
    ambientIrradiance(config.lighting).copyTo(native.irradiance)
    native.irradianceIntensity = AMBIENT_INTENSITY
    native.antiAliasing = when (config.postProcessing.antiAliasing) {
        AntiAliasingMode.NONE -> 0
        AntiAliasingMode.FXAA -> 1
        AntiAliasingMode.TAA -> 2
    }
    val bloom = config.postProcessing.bloom
    native.bloom = bloom != null
    native.bloomStrength = bloom?.strength ?: 0f
    native.bloomThreshold = (bloom?.threshold ?: 0f) > 0f
    val fog = config.fog
    native.fog = fog != null
    native.fogDistance = fog?.startDistance ?: 0f
    native.fogDensity = fog?.density ?: 0f
    (fog?.color?.toLinear() ?: FloatArray(3)).copyTo(native.fogColor, size = 3)
    sv_create(native.ptr)
}

internal actual suspend fun createRenderBackend(config: SceneConfig): RenderBackend = IosRenderBackend(config)
