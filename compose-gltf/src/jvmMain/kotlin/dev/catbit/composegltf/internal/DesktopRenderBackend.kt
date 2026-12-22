package dev.catbit.composegltf.internal

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.catbit.composegltf.AntiAliasingMode
import dev.catbit.composegltf.SceneConfig
import dev.catbit.composegltf.SceneLoadException
import javax.swing.Timer
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorSpace
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Pixmap

/** Filament rendering offscreen, with each frame read back into a Skia [image]. */
internal class DesktopRenderBackend(config: SceneConfig) : RenderBackend {

    private val scene: Long = NativeBridge.create(config.pack())
    private val pendingPicks = ArrayDeque<(Int?, Float) -> Unit>()
    private var pendingCapture: ((CapturedFrame) -> Unit)? = null

    /**
     * Filament aborts when called from any thread but the one that created it, and AWT ends its thread,
     * to start another one later, after a second without events or windows.
     */
    private val uiThreadKeeper = Timer(UI_THREAD_KEEPING_MILLIS) {}

    /** The latest frame. Snapshot state, so that drawing it is enough to follow the scene. */
    var image: Image? by mutableStateOf(null)
        private set

    init {
        if (scene == 0L) throw SceneLoadException("Filament could not start on this system")
        check(NativeBridge.loadGhost(scene, ghostModel()))
        uiThreadKeeper.start()
    }

    override val hasSurface get() = NativeBridge.hasSurface(scene)

    fun setSize(width: Int, height: Int) = NativeBridge.setOffscreen(scene, width, height)

    override fun beginLoad(document: GlbDocument, data: ByteArray) {
        val file = NativeBridge.allocateFile(scene, document.size.toLong())
        if (file == 0L) throw SceneLoadException("Not enough memory for the model")
        document.forEachPart(data) { position, bytes, offset, length ->
            NativeBridge.writeFile(file + position, bytes, offset, length)
        }
        if (!NativeBridge.commitFile(scene, document.nodes.size)) throw SceneLoadException("Filament could not read the model")
    }

    override fun pollLoad() = NativeBridge.pollLoad(scene)

    override fun unloadModel() = NativeBridge.unload(scene)

    override fun modelBounds() = FloatArray(6).also { NativeBridge.modelBounds(scene, it) }.toBounds()

    override fun nodeBounds(node: Int): Bounds? {
        val out = FloatArray(6)
        return if (NativeBridge.nodeBounds(scene, node, out)) out.toBounds() else null
    }

    override fun primitiveCount(node: Int) = NativeBridge.primitiveCount(scene, node)

    override fun materialAt(node: Int, primitive: Int) = NativeBridge.materialAt(scene, node, primitive)

    override fun setMaterialAt(node: Int, primitive: Int, material: Int) =
        NativeBridge.setMaterialAt(scene, node, primitive, material)

    override fun createMaterial(original: Int, baseColor: FloatArray?, emissive: FloatArray?) =
        NativeBridge.createMaterial(scene, original, baseColor, emissive)

    override fun destroyMaterial(material: Int) = NativeBridge.destroyMaterial(scene, material)

    override fun ghostMaterial() = NativeBridge.ghostMaterial(scene)

    override fun setVisible(node: Int, isVisible: Boolean) = NativeBridge.setVisible(scene, node, isVisible)

    override fun setTransparentPicking(isEnabled: Boolean) = NativeBridge.setTransparentPicking(scene, isEnabled)

    override fun setCamera(eye: Vec3, target: Vec3, projection: DoubleArray, near: Double, far: Double) =
        NativeBridge.setCamera(scene, eye.x, eye.y, eye.z, target.x, target.y, target.z, projection, near, far)

    override fun setLights(mainDirection: Vec3, cameraAxes: FloatArray) =
        NativeBridge.setLights(scene, mainDirection.x, mainDirection.y, mainDirection.z, cameraAxes)

    override fun pick(x: Int, y: Int, onResult: (Int?, Float) -> Unit) {
        pendingPicks += onResult
        NativeBridge.pick(scene, x, y)
    }

    override fun renderFrame(frameTimeNanos: Long) = NativeBridge.render(scene, frameTimeNanos)

    override fun pump(): Boolean {
        NativeBridge.pump(scene)
        deliverPicks()
        deliverCapture()
        return !updateImage()
    }

    override fun capture(frameTimeNanos: Long, onResult: (CapturedFrame) -> Unit): Boolean {
        if (!NativeBridge.capture(scene)) return false
        pendingCapture = onResult
        return true
    }

    private fun deliverCapture() {
        val onResult = pendingCapture ?: return
        val size = IntArray(2)
        val pixels = NativeBridge.takeCapture(scene, size) ?: return
        pendingCapture = null
        onResult(CapturedFrame(size[0], size[1], pixels))
    }

    private fun deliverPicks() {
        val depth = FloatArray(1)
        while (pendingPicks.isNotEmpty()) {
            val node = NativeBridge.takePick(scene, depth)
            if (node == NativeBridge.PICK_PENDING) return
            pendingPicks.removeFirst()(node.takeIf { it != NativeBridge.PICK_MISSED }, depth[0])
        }
    }

    /** Shows the newest finished frame. Returns whether no other one is on its way. */
    private fun updateImage(): Boolean {
        val size = IntArray(2)
        val pixels = NativeBridge.acquireFrame(scene, size)
        if (pixels != 0L) {
            val (width, height) = size
            val info = ImageInfo(width, height, ColorType.RGBA_8888, ColorAlphaType.PREMUL, ColorSpace.sRGB)
            val previous = image
            image = Pixmap.make(info, pixels, width * 4).use(::copyToImage)
            previous?.close()
            NativeBridge.releaseFrame(scene)
        }
        return !NativeBridge.pump(scene)
    }

    /** An image with pixels of its own: Skia may still be reading them when the frame is released. */
    private fun copyToImage(pixels: Pixmap): Image = Bitmap().use { bitmap ->
        bitmap.allocPixels(pixels.info)
        checkNotNull(bitmap.peekPixels()).use { pixels.readPixels(it) }
        bitmap.setImmutable() // Lets the image share the bitmap's pixels instead of copying them.
        Image.makeFromBitmap(bitmap)
    }

    override fun dispose() {
        uiThreadKeeper.stop()
        pendingPicks.clear()
        NativeBridge.destroy(scene)
        image = null
    }
}

private const val UI_THREAD_KEEPING_MILLIS = 400

private fun FloatArray.toBounds() =
    Bounds(center = Vec3(this[0], this[1], this[2]), halfExtent = Vec3(this[3], this[4], this[5]))

/** In the order scene_bridge_jni.cpp reads it. */
private fun SceneConfig.pack(): FloatArray {
    fun Boolean.toFloat() = if (this) 1f else 0f
    val main = lighting.mainLight
    val bloom = postProcessing.bloom
    return floatArrayOf(
        *main.color.toLinear().copyOf(3), main.intensity, main.castShadows.toFloat(),
        *ambientIrradiance(lighting), AMBIENT_INTENSITY,
        when (postProcessing.antiAliasing) {
            AntiAliasingMode.NONE -> 0f
            AntiAliasingMode.FXAA -> 1f
            AntiAliasingMode.TAA -> 2f
        },
        (bloom != null).toFloat(), bloom?.strength ?: 0f, ((bloom?.threshold ?: 0f) > 0f).toFloat(),
        (fog != null).toFloat(), fog?.startDistance ?: 0f, fog?.density ?: 0f,
        *(fog?.color?.toLinear()?.copyOf(3) ?: FloatArray(3)),
    )
}

internal actual suspend fun createRenderBackend(config: SceneConfig): RenderBackend = try {
    DesktopRenderBackend(config)
} catch (e: LinkageError) {
    // What touching NativeBridge throws once its library has failed to load.
    throw e.cause as? SceneLoadException ?: SceneLoadException("ComposeGLTF's native library failed to load", e)
}
