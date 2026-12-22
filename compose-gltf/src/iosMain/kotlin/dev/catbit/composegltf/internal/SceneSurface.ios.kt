@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package dev.catbit.composegltf.internal

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.viewinterop.UIKitInteropProperties
import androidx.compose.ui.viewinterop.UIKitView
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.CValue
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.readValue
import platform.CoreGraphics.CGRect
import platform.CoreGraphics.CGRectZero
import platform.CoreGraphics.CGSizeMake
import platform.Foundation.NSCoder
import platform.QuartzCore.CAMetalLayer
import platform.UIKit.UIColor
import platform.UIKit.UIView
import platform.UIKit.UIViewMeta

private class MetalView : UIView {

    @OverrideInit
    constructor(frame: CValue<CGRect>) : super(frame)

    @OverrideInit
    constructor(coder: NSCoder) : super(coder)

    val metalLayer get() = layer as CAMetalLayer

    companion object : UIViewMeta() {
        override fun layerClass() = CAMetalLayer
    }
}

@Composable
internal actual fun SceneSurface(controller: SceneController, modifier: Modifier) {
    val backend = controller.backend as IosRenderBackend? ?: return
    val background = controller.config.backgroundColor
    val metalView = remember {
        MetalView(frame = CGRectZero.readValue()).apply {
            // Compose cuts a hole in its canvas for this view, taking its own background with it.
            backgroundColor = background.toUIColor()
            metalLayer.opaque = false
        }
    }
    // Not state: nothing is composed again when it changes.
    val size = remember { arrayOf(IntSize.Zero) }
    fun applySize() {
        if (size[0].width == 0 || size[0].height == 0) return
        val drawn = size[0].limited()
        metalView.metalLayer.drawableSize = CGSizeMake(drawn.width.toDouble(), drawn.height.toDouble())
        if (!backend.hasSurface) backend.setLayer(metalView.metalLayer)
        backend.setSize(drawn.width, drawn.height)
        controller.resize(drawn)
        controller.requestFrame()
    }

    DisposableEffect(backend, metalView) {
        onDispose { backend.setLayer(null) }
    }
    SideEffect(backend, metalView) { applySize() }

    UIKitView(
        factory = { metalView },
        modifier = modifier.onSizeChanged { size[0] = it; applySize() },
        // Gestures are Compose's, as on every other platform.
        properties = UIKitInteropProperties(interactionMode = null, isNativeAccessibilityEnabled = false),
    )
}

private fun Color.toUIColor() = UIColor(
    red = red.toDouble(), green = green.toDouble(), blue = blue.toDouble(), alpha = alpha.toDouble(),
)

// One notch of a wheel is a delta of 1.
internal actual fun scrollZoomSpeed(event: PointerEvent) = 0.1f
