package dev.catbit.composegltf.internal

/** Records what it is asked to do. Every node has two primitives, sharing one material per node parity. */
internal class FakeBackend : RenderBackend {
    override var hasSurface = true
    var loadPolls = 0
    var failsToLoad = false
    var isLoaded = false
    var isDisposed = false
    var renderedFrames = 0
    var materialChanges = 0
    var pickResult: Int? = null
    var picksTransparent = true
    var skipsCaptures = 0
    var bounds = Bounds(Vec3(1f, 2f, 3f), Vec3(10f, 4f, 2f))
    var visibilityChanges = 0
    val hidden = mutableSetOf<Int>()
    val materials = mutableMapOf<Int, Pair<FloatArray?, FloatArray?>>()
    val assigned = mutableMapOf<Pair<Int, Int>, Int>()
    private var nextMaterial = 100
    private val picks = mutableListOf<(Int?, Float) -> Unit>()

    override fun beginLoad(document: GlbDocument, data: ByteArray) {
        if (failsToLoad) error("engine failure")
        isLoaded = true
    }
    override fun pollLoad() = loadPolls-- <= 0
    override fun unloadModel() {
        isLoaded = false
        materials.clear()
        assigned.clear()
        hidden.clear()
    }
    override fun modelBounds() = bounds
    override fun nodeBounds(node: Int) = Bounds(Vec3(node.toFloat(), 0f, 0f), Vec3(1f, 1f, 1f))
    override fun primitiveCount(node: Int) = 2
    override fun materialAt(node: Int, primitive: Int) = assigned[node to primitive] ?: (node % 2)
    override fun setMaterialAt(node: Int, primitive: Int, material: Int) {
        materialChanges++
        if (material < 100) assigned -= node to primitive
        else {
            check(material in materials) { "material $material is not alive" }
            assigned[node to primitive] = material
        }
    }
    override fun createMaterial(original: Int, baseColor: FloatArray?, emissive: FloatArray?): Int {
        check(original < 100 || original == GHOST) { "clones must come from the original" }
        return nextMaterial++.also { materials[it] = baseColor to emissive }
    }
    override fun destroyMaterial(material: Int) {
        check(material !in assigned.values) { "material $material is still used" }
        checkNotNull(materials.remove(material))
    }
    override fun ghostMaterial() = GHOST
    override fun setVisible(node: Int, isVisible: Boolean) {
        visibilityChanges++
        check(if (isVisible) hidden.remove(node) else hidden.add(node)) { "redundant change to $node" }
    }
    override fun setTransparentPicking(isEnabled: Boolean) { picksTransparent = isEnabled }
    override fun setCamera(eye: Vec3, target: Vec3, projection: DoubleArray, near: Double, far: Double) = Unit
    override fun setLights(mainDirection: Vec3, cameraAxes: FloatArray) = Unit
    override fun pick(x: Int, y: Int, onResult: (Int?, Float) -> Unit) { picks += onResult }
    override fun renderFrame(frameTimeNanos: Long): Boolean {
        renderedFrames++
        picks.toList().also { picks.clear() }.forEach { it(pickResult, 0.5f) }
        return true
    }
    override fun capture(frameTimeNanos: Long, onResult: (CapturedFrame) -> Unit): Boolean {
        if (skipsCaptures-- > 0) return false
        onResult(CapturedFrame(1, 1, byteArrayOf(0, 0, 0, 0)))
        return true
    }
    override fun dispose() {
        check(!isDisposed)
        isDisposed = true
    }

    fun ghosted() = assigned.filterValues { materials.getValue(it).first?.get(3)?.let { a -> a < 1f } == true }
        .keys.map { it.first }.toSet()

    companion object {
        const val GHOST = 1000
    }
}
