package dev.catbit.composegltf

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import dev.catbit.composegltf.internal.SceneController
import dev.catbit.composegltf.internal.SceneSurface
import dev.catbit.composegltf.internal.sceneGestures

/**
 * Displays the model loaded into [state]. A state can be displayed by one [SceneView] at a time.
 *
 * Dragging orbits the model, pinching or scrolling zooms, and two fingers — or the secondary button,
 * or Shift — pan. Twisting two fingers turns the model.
 *
 * [content] is drawn on top, and can follow the model: see [SceneViewScope].
 *
 * All callbacks are invoked on the UI thread.
 *
 * @param onNodeClick receives the node under the tap, and the exact position in world space, after
 * [SceneConfig.clickHighlight] is applied
 * @param onEmptyClick the tap did not hit the model
 * @param onModelRendered the first frame showing the loaded model was drawn
 */
@Composable
fun SceneView(
    state: SceneState,
    modifier: Modifier = Modifier,
    gestures: SceneGestures = SceneGestures(),
    onNodeClick: (node: SceneNode, position: Triple<Float, Float, Float>) -> Unit = { _, _ -> },
    onEmptyClick: () -> Unit = {},
    onModelLoaded: () -> Unit = {},
    onModelLoadFailed: (Throwable) -> Unit = {},
    onModelRendered: () -> Unit = {},
    onCameraChanged: (CameraPose) -> Unit = {},
    content: @Composable SceneViewScope.() -> Unit = {},
) {
    val controller = state as SceneController

    SideEffect {
        controller.onNodeClick = onNodeClick
        controller.onEmptyClick = onEmptyClick
        controller.onModelLoaded = onModelLoaded
        controller.onModelLoadFailed = onModelLoadFailed
        controller.onModelRendered = onModelRendered
        controller.onCameraChanged = onCameraChanged
    }

    Box(
        modifier
            .clipToBounds()
            .background(controller.config.backgroundColor)
            .sceneGestures(controller, gestures)
    ) {
        SceneSurface(controller, Modifier.fillMaxSize())
        remember(controller, this) { SceneViewScopeImpl(controller, this) }.content()
    }
}
