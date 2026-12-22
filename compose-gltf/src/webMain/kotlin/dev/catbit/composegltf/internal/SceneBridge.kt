@file:OptIn(ExperimentalWasmJsInterop::class)

package dev.catbit.composegltf.internal

import dev.catbit.composegltf.SceneLoadException
import dev.catbit.composegltf.resources.Res
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.JsArray
import kotlin.js.JsNumber
import kotlin.js.js
import kotlin.js.set
import kotlin.js.toJsNumber
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import org.khronos.webgl.WebGLRenderingContext
import org.khronos.webgl.WebGLTexture

/** A scene of `scene_bridge.js`; see native/scene_bridge.h, which it mirrors. */
internal external interface BridgeScene : JsAny {
    fun destroy()
    fun resize(width: Int, height: Int)
    fun allocate(size: Int)
    fun write(offset: Int, bytes: JsAny)
    fun commit(nodeCount: Int): Boolean
    fun commitGhost(): Boolean
    fun poll(): Boolean
    fun unload()
    fun modelBounds(): JsArray<JsNumber>
    fun nodeBounds(node: Int): JsArray<JsNumber>?
    fun primitiveCount(node: Int): Int
    fun materialAt(node: Int, primitive: Int): Int
    fun setMaterialAt(node: Int, primitive: Int, material: Int)
    fun createMaterial(original: Int, baseColor: JsArray<JsNumber>?, emissive: JsArray<JsNumber>?): Int
    fun destroyMaterial(material: Int)
    fun ghostMaterial(): Int
    fun setVisible(node: Int, visible: Boolean)
    fun setTransparentPicking(enabled: Boolean)
    fun setCamera(
        eyeX: Float, eyeY: Float, eyeZ: Float, targetX: Float, targetY: Float, targetZ: Float,
        projection: JsArray<JsNumber>, near: Double, far: Double,
    )
    fun setLights(x: Float, y: Float, z: Float, cameraAxes: JsArray<JsNumber>)
    fun pick(x: Int, y: Int)

    /** The oldest pick, or `null` while it has not finished. */
    fun takePick(): BridgePick?
    fun render(): Boolean
    fun pump()
    fun capture(): BridgeCapture
    fun copyTo(gl: WebGLRenderingContext, texture: WebGLTexture)
}

internal external interface BridgePick : JsAny {
    /** -1 for none. */
    val node: Int
    val depth: Float
}

internal external interface BridgeCapture : JsAny {
    val width: Int
    val height: Int

    /** A `Uint8ClampedArray`. */
    val data: JsAny
}

/** Loads the engine, if this is the first scene, and creates a scene with a JSON [config]. */
internal suspend fun createBridgeScene(config: String): BridgeScene {
    awaitScript(Res.getUri("files/filament/filament.js"))
    awaitScript(Res.getUri("files/filament/scene_bridge.js"))
    awaitCallback { done, failed -> initEngine(done, failed) }
    var failure: String? = null
    return createScene(config) { failure = it }
        ?: throw SceneLoadException("Filament could not start: $failure")
}

private suspend fun awaitScript(url: String) =
    awaitCallback { done, failed -> loadScript(resolveResource(url), done, failed) }

/**
 * Compose appends resources to the page's whole path, which gives a broken address when that ends in
 * a file name, such as `/index.html`. They are next to the page, whatever it is called.
 */
private fun resolveResource(url: String): String = js(
    """{
        const page = location.origin + location.pathname + './';
        return url.startsWith(page) ? new URL(url.slice(page.length), document.baseURI).href : url;
    }"""
)

private suspend fun awaitCallback(start: (done: () -> Unit, failed: (String) -> Unit) -> Unit) =
    suspendCancellableCoroutine { continuation ->
        start(
            { if (continuation.isActive) continuation.resume(Unit) },
            { if (continuation.isActive) continuation.resumeWithException(SceneLoadException(it)) },
        )
    }

/** Adds a script to the page, only once however many scenes there are. */
private fun loadScript(url: String, done: () -> Unit, failed: (String) -> Unit): Unit = js(
    """{
        const scripts = globalThis.composeGltfScripts || (globalThis.composeGltfScripts = new Map());
        if (!scripts.has(url)) {
            scripts.set(url, new Promise((resolve, reject) => {
                const script = document.createElement('script');
                script.src = url;
                script.onload = resolve;
                script.onerror = () => {
                    scripts.delete(url);
                    script.remove();
                    reject(new Error('Could not load ' + url));
                };
                document.head.appendChild(script);
            }));
        }
        scripts.get(url).then(() => done(), (error) => failed(String(error)));
    }"""
)

private fun initEngine(done: () -> Unit, failed: (String) -> Unit): Unit = js(
    "{ ComposeGltfBridge.init().then(() => done(), (error) => failed(String(error))); }"
)

private fun createScene(config: String, failed: (String) -> Unit): BridgeScene? = js(
    "{ try { return ComposeGltfBridge.createScene(config); } catch (error) { failed(String(error)); return null; } }"
)

internal fun FloatArray.toJs(): JsArray<JsNumber> =
    JsArray<JsNumber>().also { array -> forEachIndexed { i, value -> array[i] = value.toDouble().toJsNumber() } }

internal fun DoubleArray.toJs(): JsArray<JsNumber> =
    JsArray<JsNumber>().also { array -> forEachIndexed { i, value -> array[i] = value.toJsNumber() } }

/** Copies a `Uint8ClampedArray`. */
internal expect fun JsAny.copyToByteArray(size: Int): ByteArray

/** Hands [length] bytes from [offset] on to [write], without ever duplicating all of them. */
internal expect fun ByteArray.forEachJsChunk(offset: Int, length: Int, write: (position: Int, chunk: JsAny) -> Unit)
