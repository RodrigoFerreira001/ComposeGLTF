package dev.catbit.composegltf.internal

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.skiaCanvas
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode

@Composable
internal actual fun SceneSurface(controller: SceneController, modifier: Modifier) {
    val backend = controller.backend as DesktopRenderBackend?
    // Not state: nothing is composed again when it changes.
    val size = remember { arrayOf(IntSize.Zero) }
    fun applySize() {
        if (backend == null || size[0].width == 0 || size[0].height == 0) return
        val drawn = size[0].limited()
        backend.setSize(drawn.width, drawn.height)
        controller.resize(drawn)
        controller.requestFrame()
    }
    SideEffect(backend) { applySize() }

    Canvas(modifier.onSizeChanged { size[0] = it; applySize() }) {
        val image = backend?.image ?: return@Canvas
        drawIntoCanvas { canvas ->
            // Stretched until the first frame at a new size arrives.
            canvas.skiaCanvas.drawImageRect(
                image,
                Rect.makeWH(image.width.toFloat(), image.height.toFloat()),
                Rect.makeWH(this.size.width, this.size.height),
                SamplingMode.LINEAR,
                null,
                true,
            )
        }
    }
}

// One notch of a wheel is a delta of 1; trackpads send fractions of it.
internal actual fun scrollZoomSpeed(event: PointerEvent) = 0.1f
