package dev.catbit.composegltf.internal

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.isUnspecified
import androidx.compose.ui.unit.IntSize
import dev.catbit.composegltf.AntiAliasingMode
import dev.catbit.composegltf.CameraPose
import dev.catbit.composegltf.CameraProjection
import dev.catbit.composegltf.CameraView
import dev.catbit.composegltf.ClipPlane
import dev.catbit.composegltf.NodeVisibility
import dev.catbit.composegltf.SceneBounds
import dev.catbit.composegltf.SceneConfig
import dev.catbit.composegltf.SceneLoadException
import dev.catbit.composegltf.SceneLoadState
import dev.catbit.composegltf.SceneNode
import dev.catbit.composegltf.SceneState
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.resume
import kotlin.math.sqrt
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * The viewer's logic, shared by every platform: loading, camera, paint, selection, and deciding
 * when a frame is needed at all.
 */
internal class SceneController(
    val config: SceneConfig,
    composition: CoroutineContext,
    private val createBackend: suspend (SceneConfig) -> RenderBackend,
) : SceneState {

    var onNodeClick: (SceneNode, Triple<Float, Float, Float>) -> Unit = { _, _ -> }
    var onEmptyClick: () -> Unit = {}
    var onModelLoaded: () -> Unit = {}
    var onModelLoadFailed: (Throwable) -> Unit = {}
    var onModelRendered: () -> Unit = {}
    var onCameraChanged: (CameraPose) -> Unit = {}

    override var loadState: SceneLoadState by mutableStateOf(SceneLoadState.Idle)
        private set
    private var tree: NodeTree by mutableStateOf(NodeTree.Empty)
    override val nodes: List<SceneNode> get() = tree.nodes
    override var selectedNodes: List<SceneNode> by mutableStateOf(emptyList())
        private set
    override var modelBounds: SceneBounds? by mutableStateOf(null)
        private set

    /** Snapshot state, so that surfaces show up as soon as the engine is ready. */
    var backend: RenderBackend? by mutableStateOf(null)
        private set

    var viewport = IntSize.Zero
        private set

    private val uiContext: CoroutineContext =
        composition[ContinuationInterceptor] ?: EmptyCoroutineContext
    // Completes with null if the viewer is gone before the engine is ready.
    private val backendReady = CompletableDeferred<RenderBackend?>()
    private var isDisposed = false

    // Any number of requests between two frames collapse into one.
    private val frameRequests = Channel<Unit>(Channel.CONFLATED)
    private var sceneChanged = true
    private var cameraChanged = true
    private var settlingFrames = 0
    private val requestedPicks = ArrayList<Tap>()
    private var pendingPicks = 0
    private val requestedCaptures = ArrayList<CancellableContinuation<CapturedFrame?>>()
    private var isCapturing = false
    private var framesCapturesWaited = 0

    // Of the last frame. What anchored content reads to follow the camera.
    private var viewpoint: Viewpoint? by mutableStateOf(null)

    private var loadGeneration = 0
    private var awaitsFirstFrame = false

    private val camera = OrbitCamera(config.camera)
    private var materials: NodeMaterials? = null
    private val anchors = HashMap<String, Vec3?>()

    // By name, as nodes may be painted before the model that has them is loaded.
    private val paints = LinkedHashMap<String, Color>()
    private val visibilities = HashMap<String, NodeVisibility>()
    private var isolation: Isolation? = null

    // Worked out once per frame, however many calls were made.
    private var visibilityChanged = false

    // By node, as last told to the engine.
    private var appliedVisibility: List<NodeVisibility> by mutableStateOf(emptyList())

    private class Isolation(val names: Set<String>, val others: NodeVisibility)
    private class Tap(val x: Float, val y: Float)

    // region Frames

    /** Creates the engine, then draws whenever something changed, until cancelled. */
    suspend fun run() {
        val created = try {
            createBackend(config)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            backendReady.completeExceptionally(e)
            return
        }
        if (isDisposed) {
            created.dispose()
            return
        }
        backend = created
        backendReady.complete(created)

        while (!isDisposed) {
            do {
                val needsAnother = withFrameNanos { if (isDisposed) false else frame(it) }
            } while (needsAnother)
            frameRequests.receive()
        }
    }

    fun requestFrame() {
        sceneChanged = true
        frameRequests.trySend(Unit)
    }

    /** Draws a frame if anything changed. Returns whether to be called again on the next one. */
    fun frame(frameTimeNanos: Long): Boolean {
        val backend = backend ?: return false

        // Whatever happens while there is nowhere to draw is drawn once there is.
        if (!backend.hasSurface || viewport == IntSize.Zero) {
            giveUpOnCaptures()
            return false
        }

        if (camera.step(frameTimeNanos)) cameraChanged = true
        if (cameraChanged) {
            cameraChanged = false
            sceneChanged = true
            applyCamera(backend)
            viewpoint = camera.viewpoint()
            onCameraChanged(camera.pose)
        }
        if (visibilityChanged) applyVisibility(backend)
        if (materials?.flush() == true) sceneChanged = true
        if (requestedPicks.isNotEmpty()) startPicks(backend)

        val isUnsettled = sceneChanged || settlingFrames > 0 || pendingPicks > 0
        if (shouldCapture(isUnsettled)) {
            startCapture(backend, frameTimeNanos)
        } else if (isUnsettled && backend.renderFrame(frameTimeNanos)) {
            settlingFrames = if (sceneChanged) framesToSettle else maxOf(0, settlingFrames - 1)
            sceneChanged = false
            if (awaitsFirstFrame) {
                awaitsFirstFrame = false
                onModelRendered()
            }
        }
        val isPumping = backend.pump()
        return sceneChanged || settlingFrames > 0 || pendingPicks > 0 ||
            requestedCaptures.isNotEmpty() || camera.isAnimating || isPumping
    }

    fun resize(size: IntSize) {
        if (size.width <= 0 || size.height <= 0 || size == viewport) return
        viewport = size
        camera.aspect = size.width.toFloat() / size.height
        moveCamera {}
    }

    private fun applyCamera(backend: RenderBackend) {
        val (tx, ty, tz) = camera.pose.target
        backend.setCamera(
            camera.eye(), Vec3(tx, ty, tz), camera.projectionOf().toMatrix(), camera.near, camera.far,
        )

        val (right, up, forward) = Triple(camera.right(), camera.up(), camera.forward())
        val (x, y, z) = config.lighting.mainLight.direction
        val direction = right * x + up * y + forward * z
        val length = sqrt(direction.x * direction.x + direction.y * direction.y + direction.z * direction.z)
        backend.setLights(
            mainDirection = if (length > 0f) direction * (1 / length) else forward,
            cameraAxes = floatArrayOf(
                right.x, right.y, right.z, up.x, up.y, up.z, -forward.x, -forward.y, -forward.z,
            ),
        )
    }

    // Temporal anti-aliasing builds the image up over several frames.
    private val framesToSettle =
        if (config.postProcessing.antiAliasing == AntiAliasingMode.TAA) 32 else 1

    // endregion

    // region Loading

    override suspend fun load(data: ByteArray) = withContext(uiContext) {
        if (isDisposed) return@withContext
        val generation = ++loadGeneration
        fun isCurrent() = generation == loadGeneration && !isDisposed

        discardModel()
        paints.clear()
        visibilities.clear()
        isolation = null
        loadState = SceneLoadState.Loading

        try {
            val (document, tree) = withContext(Dispatchers.Default) {
                GlbDocument.parse(data).let { it to NodeTree(it.nodes) }
            }
            val backend = backendReady.await()
            if (backend == null || !isCurrent()) return@withContext

            backend.beginLoad(document, data)
            while (!backend.pollLoad()) {
                delay(LOAD_POLL_MILLIS)
                if (!isCurrent()) return@withContext
            }

            this@SceneController.tree = tree
            materials = NodeMaterials(backend).also {
                it.setPaints(resolve(paints))
            }
            visibilityChanged = true
            val bounds = backend.modelBounds().takeIf { it.isValid }
            modelBounds = bounds?.let { SceneBounds(it.min.toTriple(), it.max.toTriple()) }
            camera.frameModel(bounds)
            awaitsFirstFrame = true
            moveCamera {}
            loadState = SceneLoadState.Loaded
            onModelLoaded()
        } catch (e: CancellationException) {
            if (isCurrent()) {
                discardModel()
                loadState = SceneLoadState.Idle
            }
            throw e
        } catch (e: Throwable) {
            if (isCurrent()) {
                discardModel()
                val error = e as? SceneLoadException
                    ?: SceneLoadException(e.message ?: "The model could not be loaded", e)
                loadState = SceneLoadState.Failed(error)
                onModelLoadFailed(error)
            }
        }
    }

    private fun discardModel() {
        // The backend releases the variants along with the model.
        materials = null
        tree = NodeTree.Empty
        anchors.clear()
        appliedVisibility = emptyList()
        selectedNodes = emptyList()
        modelBounds = null
        awaitsFirstFrame = false
        backend?.unloadModel()
        requestFrame()
    }

    // endregion

    // region Paint and selection

    override fun paintNode(name: String, color: Color) {
        if (color.isUnspecified) return removePaint(name)
        paints[name] = color
        updateMaterials { materials -> tree.named(name).forEach { materials.setPaint(it.index, color) } }
    }

    override fun paintNodes(colors: Map<String, Color>) {
        paints.clear()
        colors.forEach { (name, color) -> if (color.isSpecified) paints[name] = color }
        updateMaterials { it.setPaints(resolve(paints)) }
    }

    override fun removePaint(name: String) {
        paints -= name
        updateMaterials { materials -> tree.named(name).forEach { materials.setPaint(it.index, null) } }
    }

    override fun resetAllPaintings() = paintNodes(emptyMap())

    override var isMultiSelection: Boolean by mutableStateOf(false)

    override fun selectNodes(names: Collection<String>) {
        val matches = tree.named(names)
        select(matches)
        moveTo(matches)
    }

    override fun clearSelection() = select(emptyList())

    private fun select(targets: List<SceneNode>) {
        selectedNodes = targets
        val color = config.clickHighlight?.color ?: config.selectHighlightColor
        updateMaterials { it.setHighlight(targets.flatMap { node -> geometryOf(node.index) }, color) }
        if (ghostUnselected) changeVisibility()
    }

    override fun focusOn(names: Collection<String>) = moveTo(tree.named(names))

    private fun moveTo(targets: List<SceneNode>) {
        val bounds = boundsOf(targets) ?: return
        moveCamera { focusOn(bounds) }
    }

    // endregion

    // region Visibility

    private var ghostUnselectedState by mutableStateOf(false)
    override var ghostUnselected: Boolean
        get() = ghostUnselectedState
        set(value) {
            if (value == ghostUnselectedState) return
            ghostUnselectedState = value
            changeVisibility()
        }

    override fun setNodesVisibility(names: Collection<String>, visibility: NodeVisibility) {
        names.forEach { visibilities[it] = visibility }
        changeVisibility()
    }

    override fun isolateNodes(names: Collection<String>, others: NodeVisibility) {
        isolation = Isolation(names.toSet(), others)
        changeVisibility()
    }

    override fun resetVisibility() {
        visibilities.clear()
        isolation = null
        changeVisibility()
    }

    private fun changeVisibility() {
        visibilityChanged = true
        // Not a scene change by itself: frame() finds out whether anything really looks different.
        frameRequests.trySend(Unit)
    }

    private fun applyVisibility(backend: RenderBackend) {
        val materials = materials ?: return
        visibilityChanged = false

        val desired = resolveVisibility()
        desired.forEachIndexed { node, visibility ->
            val isVisible = visibility != NodeVisibility.Hidden
            val wasVisible = appliedVisibility.getOrNull(node) != NodeVisibility.Hidden
            if (isVisible != wasVisible) {
                backend.setVisible(node, isVisible)
                sceneChanged = true
            }
        }
        appliedVisibility = desired

        val ghosts = desired.indices.filterTo(HashSet()) { desired[it] == NodeVisibility.Ghosted }
        // Ghosts are transparent. Those of the user let taps through; those of the selection do not.
        backend.setTransparentPicking(ghosts.isEmpty())
        if (ghostUnselected && selectedNodes.isNotEmpty()) {
            desired.indices.filterTo(ghosts) { desired[it] == NodeVisibility.Visible }
        }
        materials.setGhosts(ghosts)
    }

    /** The visibility of every node, taking its ancestors into account. */
    private fun resolveVisibility(): List<NodeVisibility> {
        val nodes = nodes
        val resolved = Array(nodes.size) { NodeVisibility.Visible }
        if (visibilities.isNotEmpty()) tree.topDown.forEach { index ->
            val node = nodes[index]
            resolved[index] = maxOf(
                visibilities[node.name] ?: NodeVisibility.Visible,
                node.parentIndex?.let(resolved::get) ?: NodeVisibility.Visible,
            )
        }
        isolation?.let { isolation ->
            val isIsolated = BooleanArray(nodes.size)
            tree.named(isolation.names).forEach { isIsolated[it.index] = true }
            tree.topDown.forEach { index ->
                if (nodes[index].parentIndex?.let(isIsolated::get) == true) isIsolated[index] = true
                if (!isIsolated[index]) resolved[index] = maxOf(resolved[index], isolation.others)
            }
        }
        return resolved.asList()
    }

    /** What stands for a node on screen: itself, or everything in it if it is a group. */
    private fun geometryOf(node: Int): List<Int> {
        val backend = backend ?: return emptyList()
        if (backend.primitiveCount(node) > 0) return listOf(node)
        return tree.subtreeOf(node).filter { backend.primitiveCount(it) > 0 }
    }

    private fun boundsOf(targets: List<SceneNode>): Bounds? =
        targets.flatMap { geometryOf(it.index) }.mapNotNull { index -> backend?.nodeBounds(index)?.takeIf { it.isValid } }.union()

    // endregion

    // region Anchors

    /** The center of what goes by [name], as long as any of it is visible. */
    fun anchorOf(name: String): Vec3? {
        val visibility = appliedVisibility
        val matches = tree.named(name)
        if (matches.none { visibility.getOrNull(it.index) == NodeVisibility.Visible }) return null
        return anchors.getOrPut(name) { boundsOf(matches)?.center }
    }

    /** Where a point is on screen, as fractions of the viewport, or [Offset.Unspecified]. */
    fun project(position: Vec3): Offset {
        val viewpoint = viewpoint ?: return Offset.Unspecified
        return if (loadState == SceneLoadState.Loaded) viewpoint.project(position) else Offset.Unspecified
    }

    // endregion

    // region Capture

    override suspend fun captureImage(): ImageBitmap? {
        val frame = withContext<CapturedFrame?>(uiContext) {
            if (isDisposed || backend?.hasSurface != true) return@withContext null
            suspendCancellableCoroutine<CapturedFrame?> { continuation ->
                requestedCaptures += continuation
                frameRequests.trySend(Unit)
            }
        }
        // Millions of pixels to go through.
        return withContext(Dispatchers.Default) { frame?.toImage(config.backgroundColor) }
    }

    /** Whether to spend this frame on a capture. It is not displayed, so whatever changed comes first. */
    private fun shouldCapture(isUnsettled: Boolean): Boolean {
        requestedCaptures.removeAll { !it.isActive }
        if (requestedCaptures.isEmpty() || isCapturing) return false
        // The scene may never settle, if the camera is being moved all the time.
        return !isUnsettled || ++framesCapturesWaited > MAX_FRAMES_CAPTURES_WAIT
    }

    private fun startCapture(backend: RenderBackend, frameTimeNanos: Long) {
        val waiting = requestedCaptures.toList()
        // The answer may come before capture() returns.
        isCapturing = true
        val hasStarted = backend.capture(frameTimeNanos) { frame ->
            isCapturing = false
            requestedCaptures -= waiting.toSet()
            answer(waiting, frame)
        }
        // Otherwise, the engine is still busy with earlier frames, and it is tried again on the next one.
        if (hasStarted) framesCapturesWaited = 0 else isCapturing = false
    }

    private fun giveUpOnCaptures() {
        val waiting = requestedCaptures.toList()
        requestedCaptures.clear()
        answer(waiting, null)
    }

    private fun answer(waiting: List<CancellableContinuation<CapturedFrame?>>, frame: CapturedFrame?) =
        waiting.forEach { if (it.isActive) it.resume(frame) }

    // endregion

    private inline fun updateMaterials(change: (NodeMaterials) -> Unit) {
        val materials = materials ?: return
        change(materials)
        // Not a scene change by itself: frame() finds out whether anything really looks different.
        frameRequests.trySend(Unit)
    }

    private fun resolve(colors: Map<String, Color>): Map<Int, Color> = buildMap {
        colors.forEach { (name, color) -> tree.named(name).forEach { put(it.index, color) } }
    }

    // endregion

    // region Input

    /** Position as fractions of the viewport. */
    fun tap(x: Float, y: Float) {
        if (loadState != SceneLoadState.Loaded || backend?.hasSurface != true) return
        requestedPicks += Tap(x, y)
        requestFrame()
    }

    private fun startPicks(backend: RenderBackend) {
        requestedPicks.forEach { tap ->
            val generation = loadGeneration
            // The camera of the frame about to be drawn, which may have moved on by the time of the answer.
            val x = (tap.x * viewport.width).toInt().coerceIn(0, viewport.width - 1)
            val y = (tap.y * viewport.height).toInt().coerceIn(0, viewport.height - 1)
            val pointAt = camera.rayThroughPick(x, y, viewport)
            pendingPicks++
            backend.pick(x, y) { index, depth ->
                pendingPicks--
                // The model may have been replaced since.
                if (generation == loadGeneration && !isDisposed) {
                    val node = index?.let(nodes::getOrNull)
                    if (node == null) onEmptyClick() else onPicked(node, pointAt(depth))
                }
            }
        }
        requestedPicks.clear()
        sceneChanged = true
    }

    private fun onPicked(node: SceneNode, position: Vec3) {
        config.clickHighlight?.let { style ->
            select(
                when {
                    isMultiSelection -> if (node in selectedNodes) selectedNodes - node else selectedNodes + node
                    style.enableToggle && selectedNodes == listOf(node) -> emptyList()
                    else -> listOf(node)
                }
            )
        }
        onNodeClick(node, position.toTriple())
    }

    private var projectionState by mutableStateOf(config.camera.projection)
    override var projection: CameraProjection
        get() = projectionState
        set(value) {
            projectionState = value
            camera.projection = value
            redrawCamera()
        }

    private var clipPlaneState: ClipPlane? by mutableStateOf(null)
    override var clipPlane: ClipPlane?
        get() = clipPlaneState
        set(value) {
            clipPlaneState = value
            camera.clipPlane = value
            redrawCamera()
        }

    fun moveCamera(movement: OrbitCamera.() -> Unit) {
        camera.movement()
        redrawCamera()
    }

    private fun redrawCamera() {
        cameraChanged = true
        frameRequests.trySend(Unit)
    }

    override fun lookFrom(view: CameraView) = moveCamera { lookFrom(view) }

    override fun resetCamera() = moveCamera { reset() }

    override fun getCurrentSceneConfig(): SceneConfig {
        val pose = camera.pose
        return config.copy(
            camera = config.camera.copy(
                initialTheta = pose.theta,
                initialPhi = pose.phi,
                initialRadius = pose.radius,
                initialTarget = pose.target,
                projection = projection,
            )
        )
    }

    // endregion

    fun dispose() {
        if (isDisposed) return
        isDisposed = true
        materials = null
        backend?.dispose()
        backend = null
        backendReady.complete(null)
        giveUpOnCaptures()
        frameRequests.trySend(Unit)
    }

    private companion object {
        const val LOAD_POLL_MILLIS = 8L
        const val MAX_FRAMES_CAPTURES_WAIT = 60
    }
}
