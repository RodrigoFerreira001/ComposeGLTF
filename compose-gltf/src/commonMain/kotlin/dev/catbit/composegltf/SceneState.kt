package dev.catbit.composegltf

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import dev.catbit.composegltf.internal.SceneController
import dev.catbit.composegltf.internal.createRenderBackend

/**
 * Owns the engine, the loaded model and everything painted on it. [SceneView] only displays it, so
 * moving a [SceneView] around the composition never reloads the model.
 *
 * Apart from [load], every function must be called on the UI thread.
 *
 * Nodes are addressed by [SceneNode.name]. A name shared by several nodes addresses all of them, and
 * an unknown name is ignored.
 *
 * Properties are snapshot state: composables that read them are updated when they change.
 *
 * @see rememberSceneState
 */
@Stable
interface SceneState {

    /** Whether there is a model, and what went wrong if it failed to load. */
    val loadState: SceneLoadState

    /** Every node of the loaded model, in file order. Empty until the model is loaded. */
    val nodes: List<SceneNode>

    /** The highlighted nodes, whether they were tapped or passed to [selectNodes]. */
    val selectedNodes: List<SceneNode>

    /** The one selected last. */
    val selectedNode: SceneNode? get() = selectedNodes.lastOrNull()

    /** The space taken by the whole model, or `null` until it is loaded. */
    val modelBounds: SceneBounds?

    /**
     * Ghosts everything but the selection, for as long as there is one, so that nothing covers it.
     * Nodes ghosted this way can still be tapped, unless others are [NodeVisibility.Ghosted].
     */
    var ghostUnselected: Boolean

    /**
     * Whether taps add nodes to the selection, or remove them, instead of replacing it. Needs
     * [SceneConfig.clickHighlight].
     */
    var isMultiSelection: Boolean

    /** Hides part of the model. It affects what can be tapped, but not what gets framed. */
    var clipPlane: ClipPlane?

    /** How depth is displayed. Starts as [CameraConfig.projection]. */
    var projection: CameraProjection

    /**
     * Replaces the current model, dropping its paint, highlight and visibility. Returns once the model is
     * ready or has failed to load; a later call supersedes this one. [clipPlane], [projection],
     * [ghostUnselected] and [isMultiSelection] are kept.
     *
     * Failures are reported by [loadState] and `onModelLoadFailed`, never thrown. Paint and
     * visibility set while the model loads are kept and show up with it. [data] is not retained.
     *
     * @param data a GLB file, or a glTF file with its buffers embedded
     */
    suspend fun load(data: ByteArray)

    /**
     * Paints a node. Textures are kept and tinted by the color, so dark ones make it look darker.
     *
     * Unlike selection and visibility, paint does not reach the descendants of the node: painting a group
     * without geometry of its own does nothing.
     *
     * @param color [Color.Unspecified] removes the paint
     */
    fun paintNode(name: String, color: Color)

    /**
     * Paints exactly these nodes, clearing every other one. Suits state that comes from elsewhere:
     *
     * ```kotlin
     * LaunchedEffect(status) { scene.paintNodes(status.mapValues { it.value.color }) }
     * ```
     */
    fun paintNodes(colors: Map<String, Color>)

    /** Gives a node its original color back. */
    fun removePaint(name: String)

    /** Gives every node its original color back. */
    fun resetAllPaintings()

    /**
     * Shows, ghosts or hides nodes along with all of their descendants. When a node and its ancestors
     * disagree, the least visible wins.
     */
    fun setNodesVisibility(names: Collection<String>, visibility: NodeVisibility)

    /** Leaves only these nodes, and their descendants, at full visibility. Replaces earlier calls. */
    fun isolateNodes(names: Collection<String>, others: NodeVisibility = NodeVisibility.Ghosted)

    /** Undoes [setNodesVisibility] and [isolateNodes]. */
    fun resetVisibility()

    /**
     * Highlights the node, instead of any other, and moves the camera to it. For a group, that means
     * everything in it.
     */
    fun selectNode(name: String) = selectNodes(listOf(name))

    /**
     * Highlights these nodes, instead of any other, and moves the camera to frame them all. If no node
     * has these names, it only clears the selection.
     */
    fun selectNodes(names: Collection<String>)

    /** Removes the highlight from every node. The camera stays where it is. */
    fun clearSelection()

    /** Moves the camera to frame these nodes, along with their descendants. */
    fun focusOn(names: Collection<String>)

    /** Moves the camera to frame the whole model from one of the usual directions. */
    fun lookFrom(view: CameraView)

    /** Moves the camera back to where it started. Paint and highlight are left alone. */
    fun resetCamera()

    /**
     * Takes a picture of the model as displayed, background included and [SceneView]'s content
     * excluded. `null` if no [SceneView] is displaying it. See [encodeToPng] to save it.
     */
    suspend fun captureImage(): ImageBitmap?

    /**
     * The current configuration, with the camera's current pose and [projection] as its initial ones. Pass
     * it to [rememberSceneState] to get back to the same view later. Paint, visibility and [clipPlane] are
     * not part of it.
     */
    fun getCurrentSceneConfig(): SceneConfig
}

/** Where [SceneState.load] is at. */
sealed interface SceneLoadState {
    /** Nothing was loaded yet, or loading was cancelled. */
    data object Idle : SceneLoadState

    /** A model is being loaded. The previous one is already gone. */
    data object Loading : SceneLoadState

    /** The model is ready. */
    data object Loaded : SceneLoadState

    /**
     * The model could not be loaded, and there is none.
     *
     * @property error what `onModelLoadFailed` received
     */
    data class Failed(val error: Throwable) : SceneLoadState
}

/** The model could not be loaded: the file is invalid, or it needs something unsupported. */
class SceneLoadException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Creates a [SceneState], along with its engine, and disposes of both when it leaves the composition.
 *
 * Call it above whatever moves or replaces the [SceneView], so that the model outlives it. Changes in
 * screen size are such a case.
 *
 * ```kotlin
 * val scene = rememberSceneState()
 * LaunchedEffect(model) { scene.load(model) }
 * SceneView(scene, Modifier.fillMaxSize())
 * ```
 *
 * @param config only read when the state is created
 */
@Composable
fun rememberSceneState(config: SceneConfig = SceneConfig()): SceneState {
    val scope = rememberCoroutineScope()
    val controller = remember { SceneController(config, scope.coroutineContext, ::createRenderBackend) }
    LaunchedEffect(controller) { controller.run() }
    DisposableEffect(controller) { onDispose { controller.dispose() } }
    return controller
}
