@file:OptIn(ExperimentalWasmJsInterop::class)

package dev.catbit.composegltf.internal

import androidx.compose.ui.platform.webgl.WebGLRenderTarget
import dev.catbit.composegltf.SceneConfig
import dev.catbit.composegltf.SceneLoadException
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsArray
import kotlin.js.JsNumber
import kotlin.js.get
import kotlin.js.toDouble
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * Filament in a WebGL context of its own, with each frame copied to the texture Compose shows.
 *
 * Sharing Compose's context would spare the copy, but both engines cache the state of the context
 * they draw to, and Filament's bindings give no way to invalidate its cache.
 */
internal class WebRenderBackend(private val scene: BridgeScene) : RenderBackend {

    private val pendingPicks = ArrayDeque<(Int?, Float) -> Unit>()

    var target: WebGLRenderTarget? = null

    init {
        val ghost = ghostModel()
        scene.allocate(ghost.size)
        ghost.forEachJsChunk(0, ghost.size, scene::write)
        check(scene.commitGhost())
    }

    override val hasSurface get() = target != null

    fun setSize(width: Int, height: Int) = scene.resize(width, height)

    override fun beginLoad(document: GlbDocument, data: ByteArray) {
        scene.allocate(document.size)
        document.forEachPart(data) { start, bytes, offset, length ->
            bytes.forEachJsChunk(offset, length) { position, chunk -> scene.write(start + position, chunk) }
        }
        if (!scene.commit(document.nodes.size)) throw SceneLoadException("Filament could not read the model")
    }

    override fun pollLoad() = scene.poll()

    override fun unloadModel() = scene.unload()

    override fun modelBounds() = scene.modelBounds().toBounds()

    override fun nodeBounds(node: Int) = scene.nodeBounds(node)?.toBounds()

    override fun primitiveCount(node: Int) = scene.primitiveCount(node)

    override fun materialAt(node: Int, primitive: Int) = scene.materialAt(node, primitive)

    override fun setMaterialAt(node: Int, primitive: Int, material: Int) =
        scene.setMaterialAt(node, primitive, material)

    override fun createMaterial(original: Int, baseColor: FloatArray?, emissive: FloatArray?) =
        scene.createMaterial(original, baseColor?.toJs(), emissive?.toJs())

    override fun destroyMaterial(material: Int) = scene.destroyMaterial(material)

    override fun ghostMaterial() = scene.ghostMaterial()

    override fun setVisible(node: Int, isVisible: Boolean) = scene.setVisible(node, isVisible)

    override fun setTransparentPicking(isEnabled: Boolean) = scene.setTransparentPicking(isEnabled)

    override fun setCamera(eye: Vec3, target: Vec3, projection: DoubleArray, near: Double, far: Double) =
        scene.setCamera(eye.x, eye.y, eye.z, target.x, target.y, target.z, projection.toJs(), near, far)

    override fun setLights(mainDirection: Vec3, cameraAxes: FloatArray) =
        scene.setLights(mainDirection.x, mainDirection.y, mainDirection.z, cameraAxes.toJs())

    override fun pick(x: Int, y: Int, onResult: (Int?, Float) -> Unit) {
        pendingPicks += onResult
        scene.pick(x, y)
    }

    override fun renderFrame(frameTimeNanos: Long): Boolean {
        val target = target ?: return false
        if (!scene.render()) return false
        return target.render { scene.copyTo(target.webGLContext, target.webGlTexture) }
    }

    override fun capture(frameTimeNanos: Long, onResult: (CapturedFrame) -> Unit): Boolean {
        if (!renderFrame(frameTimeNanos)) return false
        val capture = scene.capture()
        val (width, height) = capture.width to capture.height
        onResult(CapturedFrame(width, height, capture.data.copyToByteArray(width * height * 4)))
        return true
    }

    override fun pump(): Boolean {
        if (pendingPicks.isEmpty()) return false
        scene.pump()
        while (pendingPicks.isNotEmpty()) {
            val pick = scene.takePick() ?: break
            pendingPicks.removeFirst()(pick.node.takeIf { it >= 0 }, pick.depth)
        }
        return pendingPicks.isNotEmpty()
    }

    override fun dispose() {
        pendingPicks.clear()
        target = null
        scene.destroy()
    }

    private fun JsArray<JsNumber>.toBounds(): Bounds {
        fun at(i: Int) = get(i)!!.toDouble().toFloat()
        return Bounds(center = Vec3(at(0), at(1), at(2)), halfExtent = Vec3(at(3), at(4), at(5)))
    }
}

internal actual suspend fun createRenderBackend(config: SceneConfig): RenderBackend =
    WebRenderBackend(createBridgeScene(config.toJson()))

/** What the constructor of `Scene` in `scene_bridge.js` reads. */
private fun SceneConfig.toJson() = buildJsonObject {
    fun FloatArray.toJson(size: Int = this.size) = JsonArray(take(size).map(::JsonPrimitive))

    put("mainColor", lighting.mainLight.color.toLinear().toJson(3))
    put("mainIntensity", lighting.mainLight.intensity)
    put("mainCastsShadows", lighting.mainLight.castShadows)
    put("irradiance", ambientIrradiance(lighting).toJson())
    put("irradianceIntensity", AMBIENT_INTENSITY)
    put("antiAliasing", postProcessing.antiAliasing.name)
    postProcessing.bloom?.let { bloom ->
        putJsonObject("bloom") {
            put("strength", bloom.strength)
            put("threshold", bloom.threshold > 0f)
        }
    }
    fog?.let { fog ->
        putJsonObject("fog") {
            put("distance", fog.startDistance)
            put("density", fog.density)
            put("color", fog.color.toLinear().toJson(3))
        }
    }
}.toString()
