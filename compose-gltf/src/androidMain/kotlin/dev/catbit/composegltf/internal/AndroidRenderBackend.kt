package dev.catbit.composegltf.internal

import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SharedMemory
import android.view.Surface
import androidx.annotation.RequiresApi
import com.google.android.filament.Box
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.IndirectLight
import com.google.android.filament.LightManager
import com.google.android.filament.MaterialInstance
import com.google.android.filament.Renderer
import com.google.android.filament.SwapChain
import com.google.android.filament.SwapChainFlags
import com.google.android.filament.Texture
import com.google.android.filament.View
import com.google.android.filament.Viewport
import com.google.android.filament.gltfio.AssetLoader
import com.google.android.filament.gltfio.FilamentAsset
import com.google.android.filament.gltfio.Gltfio
import com.google.android.filament.gltfio.ResourceLoader
import com.google.android.filament.gltfio.UbershaderProvider
import dev.catbit.composegltf.AntiAliasingMode
import dev.catbit.composegltf.SceneConfig
import dev.catbit.composegltf.SceneLoadException
import java.nio.ByteBuffer
import kotlin.math.abs

/** Filament's own Android bindings, drawing straight to a [Surface]. */
internal class AndroidRenderBackend(config: SceneConfig) : RenderBackend {

    private val mainThread = Handler(Looper.getMainLooper())
    private val engine = Engine.create()
    private val renderer = engine.createRenderer()
    private val scene = engine.createScene()
    private val view = engine.createView()
    private val cameraEntity = EntityManager.get().create()
    private val camera = engine.createCamera(cameraEntity)
    private val mainLight = EntityManager.get().create()
    private val indirectLight: IndirectLight
    private val materialProvider = UbershaderProvider(engine)
    private val assetLoader = AssetLoader(engine, materialProvider, EntityManager.get())

    private var swapChain: SwapChain? = null
    private var width = 1
    private var height = 1
    private var isDisposed = false

    /** Never added to the scene: only its material is of use. */
    private val ghost: FilamentAsset

    private var pendingReadbacks = 0
    private var asset: FilamentAsset? = null
    private var resourceLoader: ResourceLoader? = null
    private var entityByNode = IntArray(0)
    private val nodeByEntity = HashMap<Int, Int>()

    /** Handles are positions in this list. Only the clones are ours to destroy. */
    private class Material(val instance: MaterialInstance, val isClone: Boolean)
    private val materials = ArrayList<Material?>()
    private val freeMaterials = ArrayDeque<Int>()
    private val originalHandles = HashMap<Long, Int>()

    init {
        // The background belongs to Compose: everything but the model is transparent.
        renderer.clearOptions = Renderer.ClearOptions().apply { clear = true }

        view.scene = scene
        view.camera = camera
        view.blendMode = View.BlendMode.TRANSLUCENT
        view.isTransparentPickingEnabled = true
        view.antiAliasing = when (config.postProcessing.antiAliasing) {
            AntiAliasingMode.FXAA -> View.AntiAliasing.FXAA
            else -> View.AntiAliasing.NONE
        }
        if (config.postProcessing.antiAliasing == AntiAliasingMode.TAA) {
            view.temporalAntiAliasingOptions = View.TemporalAntiAliasingOptions().apply { enabled = true }
        }
        config.postProcessing.bloom?.let { bloom ->
            view.bloomOptions = View.BloomOptions().apply {
                enabled = true
                strength = bloom.strength
                threshold = bloom.threshold > 0f
            }
        }
        config.fog?.let { fog ->
            view.fogOptions = View.FogOptions().apply {
                enabled = true
                distance = fog.startDistance
                density = fog.density
                color = fog.color.toLinear().copyOf(3)
            }
        }

        val main = config.lighting.mainLight
        val (r, g, b) = main.color.toLinear()
        LightManager.Builder(LightManager.Type.DIRECTIONAL)
            .color(r, g, b)
            .intensity(main.intensity)
            .direction(0f, -1f, 0f)
            .castShadows(main.castShadows)
            .build(engine, mainLight)
        scene.addEntity(mainLight)

        indirectLight = IndirectLight.Builder()
            .irradiance(2, ambientIrradiance(config.lighting))
            .intensity(AMBIENT_INTENSITY)
            .build(engine)
        scene.indirectLight = indirectLight

        val ghostModel = ghostModel()
        ghost = withNativeBuffer(ghostModel.size) { file ->
            file.put(ghostModel).flip()
            checkNotNull(assetLoader.createAsset(file))
        }
    }

    override val hasSurface get() = swapChain != null

    /** Starts drawing to [surface], or stops, in which case it can be destroyed on return. */
    fun setSurface(surface: Surface?) {
        if (isDisposed) return
        swapChain?.let {
            engine.destroySwapChain(it)
            engine.flushAndWait()
        }
        swapChain = surface?.let { engine.createSwapChain(it, SwapChainFlags.CONFIG_TRANSPARENT) }
    }

    fun setSize(width: Int, height: Int) {
        if (isDisposed) return
        this.width = width
        this.height = height
        view.viewport = Viewport(0, 0, width, height)
    }

    override fun beginLoad(document: GlbDocument, data: ByteArray) {
        unloadModel()
        // gltfio keeps its own copy, so ours only lives for as long as the asset is being created.
        val asset = withNativeBuffer(document.size) { file ->
            document.forEachPart(data) { _, bytes, offset, length -> file.put(bytes, offset, length) }
            file.flip()
            assetLoader.createAsset(file)
        } ?: throw SceneLoadException("Filament could not read the model")
        this.asset = asset

        // Nodes were renamed to their index before the file got here: see GlbDocument.
        entityByNode = IntArray(document.nodes.size)
        asset.entities.forEach { entity ->
            val name = asset.getName(entity) ?: return@forEach
            val node = name.toIntOrNull()?.takeIf(entityByNode.indices::contains)
                ?: throw SceneLoadException("Filament could not match the nodes of the model")
            entityByNode[node] = entity
            nodeByEntity[entity] = node
        }

        val loader = ResourceLoader(engine, true)
        resourceLoader = loader
        if (!loader.asyncBeginLoad(asset)) throw SceneLoadException("Filament could not read the model")
    }

    override fun pollLoad(): Boolean {
        val asset = asset ?: return false
        val loader = resourceLoader ?: return true
        loader.asyncUpdateLoad()
        if (loader.asyncGetLoadProgress() < 1f) return false

        loader.destroy()
        resourceLoader = null
        asset.releaseSourceData()
        scene.addEntities(asset.entities)
        return true
    }

    override fun unloadModel() {
        resourceLoader?.let {
            it.asyncCancelLoad()
            it.destroy()
        }
        resourceLoader = null
        asset?.let {
            scene.removeEntities(it.entities)
            // Renderables first: a material instance cannot be destroyed while one uses it.
            assetLoader.destroyAsset(it)
        }
        asset = null
        materials.forEach { if (it?.isClone == true) engine.destroyMaterialInstance(it.instance) }
        materials.clear()
        freeMaterials.clear()
        originalHandles.clear()
        entityByNode = IntArray(0)
        nodeByEntity.clear()
    }

    override fun modelBounds() = checkNotNull(asset).boundingBox.toBounds()

    override fun nodeBounds(node: Int): Bounds? {
        val renderable = renderableOf(node)
        if (renderable == 0) return null
        val (center, halfExtent) = engine.renderableManager.getAxisAlignedBoundingBox(renderable, null)
            .let { it.center to it.halfExtent }
        val transforms = engine.transformManager
        val m = transforms.getWorldTransform(transforms.getInstance(entityByNode[node]), null as FloatArray?)
        fun row(i: Int) = (0..2).map { m[it * 4 + i] }
        fun center(i: Int) = m[12 + i] + row(i).foldIndexed(0f) { axis, sum, v -> sum + v * center[axis] }
        fun extent(i: Int) = row(i).foldIndexed(0f) { axis, sum, v -> sum + abs(v) * halfExtent[axis] }
        return Bounds(Vec3(center(0), center(1), center(2)), Vec3(extent(0), extent(1), extent(2)))
    }

    override fun primitiveCount(node: Int): Int {
        val renderable = renderableOf(node)
        return if (renderable == 0) 0 else engine.renderableManager.getPrimitiveCount(renderable)
    }

    override fun materialAt(node: Int, primitive: Int): Int {
        // Every call makes a new object; the native one behind it is what identifies the material.
        val instance = engine.renderableManager.getMaterialInstanceAt(renderableOf(node), primitive)
        return originalHandles.getOrPut(instance.nativeObject) {
            materials += Material(instance, isClone = false)
            materials.lastIndex
        }
    }

    override fun setMaterialAt(node: Int, primitive: Int, material: Int) {
        val instance = checkNotNull(materials[material]).instance
        engine.renderableManager.setMaterialInstanceAt(renderableOf(node), primitive, instance)
    }

    override fun createMaterial(original: Int, baseColor: FloatArray?, emissive: FloatArray?): Int {
        val clone = MaterialInstance.duplicate(checkNotNull(materials[original]).instance, null)
        // Not every material has both: unlit ones, or the one of primitives that cannot be drawn.
        val has = clone.material::hasParameter
        baseColor?.takeIf { has("baseColorFactor") }?.let { (r, g, b, a) -> clone.setParameter("baseColorFactor", r, g, b, a) }
        emissive?.takeIf { has("emissiveFactor") }?.let { (r, g, b) -> clone.setParameter("emissiveFactor", r, g, b) }
        val material = Material(clone, isClone = true)
        val handle = freeMaterials.removeLastOrNull()
        if (handle == null) {
            materials += material
            return materials.lastIndex
        }
        materials[handle] = material
        return handle
    }

    override fun destroyMaterial(material: Int) {
        engine.destroyMaterialInstance(checkNotNull(materials[material]).instance)
        materials[material] = null
        freeMaterials += material
    }

    override fun ghostMaterial(): Int {
        val renderables = engine.renderableManager
        val instance = renderables.getMaterialInstanceAt(renderables.getInstance(ghost.renderableEntities.first()), 0)
        materials += Material(instance, isClone = false)
        return materials.lastIndex
    }

    override fun setVisible(node: Int, isVisible: Boolean) {
        val renderable = renderableOf(node)
        // Views draw layer 0 only.
        if (renderable != 0) engine.renderableManager.setLayerMask(renderable, 0x1, if (isVisible) 0x1 else 0x0)
    }

    override fun setTransparentPicking(isEnabled: Boolean) {
        view.isTransparentPickingEnabled = isEnabled
    }

    override fun setCamera(eye: Vec3, target: Vec3, projection: DoubleArray, near: Double, far: Double) {
        camera.setCustomProjection(projection, near, far)
        camera.lookAt(
            eye.x.toDouble(), eye.y.toDouble(), eye.z.toDouble(),
            target.x.toDouble(), target.y.toDouble(), target.z.toDouble(),
            0.0, 1.0, 0.0,
        )
    }

    override fun setLights(mainDirection: Vec3, cameraAxes: FloatArray) {
        val lights = engine.lightManager
        lights.setDirection(lights.getInstance(mainLight), mainDirection.x, mainDirection.y, mainDirection.z)
        // Turns the irradiance, defined in camera space, along with the camera.
        indirectLight.setRotation(cameraAxes)
    }

    override fun pick(x: Int, y: Int, onResult: (Int?, Float) -> Unit) {
        view.pick(x, height - 1 - y, mainThread) { result ->
            if (!isDisposed) onResult(nodeByEntity[result.renderable], result.depth)
        }
    }

    override fun renderFrame(frameTimeNanos: Long): Boolean {
        val swapChain = swapChain ?: return false
        if (!renderer.beginFrame(swapChain, frameTimeNanos)) return false
        renderer.render(view)
        renderer.endFrame()
        return true
    }

    override fun capture(frameTimeNanos: Long, onResult: (CapturedFrame) -> Unit): Boolean {
        // What is on screen cannot be read back, so the scene is drawn once more, elsewhere.
        val swapChain = engine.createSwapChain(
            width, height, SwapChainFlags.CONFIG_TRANSPARENT or SwapChainFlags.CONFIG_READABLE,
        )
        val isDrawn = renderer.beginFrame(swapChain, frameTimeNanos)
        if (isDrawn) {
            renderer.render(view)
            val (width, height) = width to height
            val pixels = ByteBuffer.allocateDirect(width * height * 4)
            val descriptor = Texture.PixelBufferDescriptor(
                pixels, Texture.Format.RGBA, Texture.Type.UBYTE, 1, 0, 0, 0, mainThread,
            ) {
                pendingReadbacks--
                if (!isDisposed) onResult(CapturedFrame(width, height, ByteArray(pixels.capacity()).also {
                    pixels.rewind()
                    pixels.get(it)
                }))
            }
            renderer.readPixels(0, 0, width, height, descriptor)
            pendingReadbacks++
            renderer.endFrame()
        }
        engine.destroySwapChain(swapChain)
        return isDrawn
    }

    override fun pump(): Boolean {
        // OpenGL only finds out that pixels have arrived when it is given something to do. Not with
        // skipFrame(), which aborts: it goes back to the last swap chain used, by now destroyed.
        if (pendingReadbacks > 0) renderFrame(System.nanoTime())
        return pendingReadbacks > 0
    }

    override fun dispose() {
        unloadModel()
        assetLoader.destroyAsset(ghost)
        setSurface(null)
        isDisposed = true
        assetLoader.destroy()
        materialProvider.destroyMaterials()
        materialProvider.destroy()
        engine.destroyEntity(mainLight)
        engine.destroyIndirectLight(indirectLight)
        engine.destroyView(view)
        engine.destroyScene(scene)
        engine.destroyCameraComponent(cameraEntity)
        engine.destroyRenderer(renderer)
        EntityManager.get().destroy(mainLight)
        EntityManager.get().destroy(cameraEntity)
        engine.destroy()
    }

    /** 0 for nodes without geometry. */
    private fun renderableOf(node: Int): Int {
        val entity = entityByNode.getOrElse(node) { 0 }
        return if (entity == 0) 0 else engine.renderableManager.getInstance(entity)
    }

    private fun Box.toBounds() =
        Bounds(Vec3(center[0], center[1], center[2]), Vec3(halfExtent[0], halfExtent[1], halfExtent[2]))
}

/**
 * Runs [block] with a buffer that native code can read, and that is gone right after.
 *
 * Direct buffers are allocated in the Java heap, which a large model could exhaust, and stay there
 * until the garbage collector runs. Shared memory has neither problem.
 */
private fun <T> withNativeBuffer(size: Int, block: (ByteBuffer) -> T): T =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) withSharedMemory(size, block)
    else block(ByteBuffer.allocateDirect(size))

@RequiresApi(Build.VERSION_CODES.O_MR1)
private fun <T> withSharedMemory(size: Int, block: (ByteBuffer) -> T): T =
    SharedMemory.create("composegltf", size).use { memory ->
        val buffer = memory.mapReadWrite()
        try {
            block(buffer)
        } finally {
            SharedMemory.unmap(buffer)
        }
    }

internal actual suspend fun createRenderBackend(config: SceneConfig): RenderBackend {
    Gltfio.init()
    return AndroidRenderBackend(config)
}
