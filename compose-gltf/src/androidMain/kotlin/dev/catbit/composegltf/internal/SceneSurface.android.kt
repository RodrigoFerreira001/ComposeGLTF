package dev.catbit.composegltf.internal

import androidx.compose.foundation.AndroidEmbeddedExternalSurface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.unit.IntSize

@Composable
internal actual fun SceneSurface(controller: SceneController, modifier: Modifier) {
    val backend = controller.backend as AndroidRenderBackend? ?: return

    // Embedded, unlike a SurfaceView, takes part in clipping, scrolling and drawing order.
    AndroidEmbeddedExternalSurface(modifier, isOpaque = false) {
        onSurface { surface, width, height ->
            fun resize(width: Int, height: Int) {
                backend.setSize(width, height)
                controller.resize(IntSize(width, height))
                controller.requestFrame()
            }
            backend.setSurface(surface)
            resize(width, height)
            surface.onChanged { newWidth, newHeight -> resize(newWidth, newHeight) }
            surface.onDestroyed { backend.setSurface(null) }
        }
    }
}

// One notch of a wheel is a delta of 1.
internal actual fun scrollZoomSpeed(event: PointerEvent) = 0.1f
