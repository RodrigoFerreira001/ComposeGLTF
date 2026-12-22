package dev.catbit.composegltf.internal

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.webgl.rememberWebGLRenderTarget
import androidx.compose.ui.unit.IntSize

@Composable
internal actual fun SceneSurface(controller: SceneController, modifier: Modifier) {
    val backend = controller.backend as WebRenderBackend?
    var size by remember { mutableStateOf(IntSize.Zero) }

    Box(modifier.onSizeChanged { size = it }) {
        if (backend == null || size.width == 0 || size.height == 0) return@Box
        val target = rememberWebGLRenderTarget(size) ?: return@Box

        DisposableEffect(backend, target, size) {
            backend.target = target
            backend.setSize(size.width, size.height)
            controller.resize(size)
            controller.requestFrame()
            onDispose { backend.target = null }
        }
        Image(
            painter = target.painter,
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.FillBounds,
        )
    }
}

// Browsers report scrolling in pixels, and pinching on a trackpad as scrolling with Ctrl pressed,
// in much smaller steps.
internal actual fun scrollZoomSpeed(event: PointerEvent) =
    if (event.keyboardModifiers.isCtrlPressed) 0.01f else 0.0015f
