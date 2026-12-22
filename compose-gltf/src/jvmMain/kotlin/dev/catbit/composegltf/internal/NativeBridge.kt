package dev.catbit.composegltf.internal

import dev.catbit.composegltf.SceneLoadException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * JNI bindings of native/scene_bridge_jni.cpp; see native/scene_bridge.h for what each function does.
 */
internal object NativeBridge {

    init {
        load()
    }

    external fun create(config: FloatArray): Long
    external fun destroy(scene: Long)
    external fun setOffscreen(scene: Long, width: Int, height: Int)
    external fun hasSurface(scene: Long): Boolean
    /** The address to give to [writeFile] before calling [commitFile], or zero. */
    external fun allocateFile(scene: Long, size: Long): Long
    external fun writeFile(address: Long, bytes: ByteArray, offset: Int, length: Int)
    external fun commitFile(scene: Long, nodeCount: Int): Boolean
    external fun pollLoad(scene: Long): Boolean
    external fun unload(scene: Long)
    external fun modelBounds(scene: Long, out: FloatArray)
    external fun nodeBounds(scene: Long, node: Int, out: FloatArray): Boolean
    external fun primitiveCount(scene: Long, node: Int): Int
    external fun materialAt(scene: Long, node: Int, primitive: Int): Int
    external fun setMaterialAt(scene: Long, node: Int, primitive: Int, material: Int)
    external fun createMaterial(scene: Long, original: Int, baseColor: FloatArray?, emissive: FloatArray?): Int
    external fun destroyMaterial(scene: Long, material: Int)
    external fun setCamera(
        scene: Long, eyeX: Float, eyeY: Float, eyeZ: Float, targetX: Float, targetY: Float, targetZ: Float,
        projection: DoubleArray, near: Double, far: Double,
    )
    external fun setLights(scene: Long, x: Float, y: Float, z: Float, cameraAxes: FloatArray)
    external fun pick(scene: Long, x: Int, y: Int)

    external fun loadGhost(scene: Long, file: ByteArray): Boolean
    external fun ghostMaterial(scene: Long): Int
    external fun setVisible(scene: Long, node: Int, isVisible: Boolean)
    external fun setTransparentPicking(scene: Long, isEnabled: Boolean)

    /** The picked node, whose depth is written to [depth], [PICK_MISSED], or [PICK_PENDING]. */
    external fun takePick(scene: Long, depth: FloatArray): Int
    external fun capture(scene: Long): Boolean

    /** The pixels of a finished capture, or `null`. Its width and height are written to [size]. */
    external fun takeCapture(scene: Long, size: IntArray): ByteArray?
    external fun render(scene: Long, frameTimeNanos: Long): Boolean
    external fun pump(scene: Long): Boolean

    /** The address of the frame's pixels, or 0. Its width and height are written to [size]. */
    external fun acquireFrame(scene: Long, size: IntArray): Long
    external fun releaseFrame(scene: Long)

    const val PICK_MISSED = -1
    const val PICK_PENDING = -2

    private fun load() {
        val path = nativeLibraryPath()
        val library = NativeBridge::class.java.getResourceAsStream("/$path")
            ?: throw SceneLoadException("ComposeGLTF has no native library for this system ($path)")
        val file = Files.createTempFile("composegltf", path.substringAfterLast('/'))
        library.use { Files.copy(it, file, StandardCopyOption.REPLACE_EXISTING) }
        file.toFile().deleteOnExit()
        System.load(file.toString())
    }
}

/** Where the library for this system is, or would be, in the resources. */
internal fun nativeLibraryPath(): String {
    val os = System.getProperty("os.name").lowercase()
    val arch = when (val name = System.getProperty("os.arch").lowercase()) {
        "aarch64", "arm64" -> "arm64"
        "amd64", "x86_64" -> "x64"
        else -> name
    }
    return when {
        "mac" in os -> "native/macos-$arch/libcomposegltf.dylib"
        "windows" in os -> "native/windows-$arch/composegltf.dll"
        else -> "native/linux-$arch/libcomposegltf.so"
    }
}
