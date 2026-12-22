package dev.catbit.composegltf.internal

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.util.fastAll
import androidx.compose.ui.util.fastAny
import androidx.compose.ui.util.fastFilter
import androidx.compose.ui.util.fastForEach
import dev.catbit.composegltf.SceneGestures
import kotlin.math.PI
import kotlin.math.exp

internal fun Modifier.sceneGestures(controller: SceneController, gestures: SceneGestures): Modifier = this
    .pointerInput(controller, gestures) {
        awaitEachGesture { trackGesture(controller, gestures) }
    }
    .pointerInput(controller, gestures.zoom) {
        if (!gestures.zoom) return@pointerInput
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent()
                if (event.type != PointerEventType.Scroll) continue
                val delta = event.changes.first().scrollDelta.y
                if (delta == 0f) continue
                controller.moveCamera { zoom(scrollZoom(delta, event)) }
                event.changes.fastForEach { it.consume() }
            }
        }
    }

/**
 * One finger orbits, two do everything else at once. A gesture that never leaves the touch slop is
 * a tap, unless a second finger took part in it.
 */
private suspend fun AwaitPointerEventScope.trackGesture(
    controller: SceneController,
    gestures: SceneGestures,
) {
    // Not awaitFirstDown(), which ignores every mouse button but the primary one.
    val downEvent = awaitDown()
    val down = downEvent.changes.first()
    val isTappable = gestures.tap && !downEvent.buttons.isSecondaryPressed
    var isDrag = false
    var beforeSlop = Offset.Zero
    val height = size.height.toFloat().coerceAtLeast(1f)

    while (true) {
        val event = awaitPointerEvent()
        val pressed = event.changes.fastFilter { it.pressed }

        // Someone else, such as a sheet being dragged, took the gesture over.
        if (event.changes.fastAny { it.isConsumed }) return

        if (pressed.size >= 2) {
            isDrag = true
            val pan = event.calculatePan()
            val zoom = event.calculateZoom()
            val rotation = event.calculateRotation()
            controller.moveCamera {
                if (gestures.pan) pan(pan.x / height, pan.y / height)
                if (gestures.zoom && zoom > 0f) zoom(zoom)
                if (gestures.rotate) turn(rotation * PI.toFloat() / 180)
            }
            if (gestures.pan || gestures.zoom || gestures.rotate) event.changes.fastForEach { it.consume() }
        } else if (pressed.size == 1) {
            val change = pressed.first()
            var delta = change.positionChange()
            if (!isDrag) {
                beforeSlop += delta
                if (beforeSlop.getDistance() <= viewConfiguration.touchSlop) continue
                isDrag = true
                delta = beforeSlop
            }
            val isPan = event.buttons.isSecondaryPressed || event.keyboardModifiers.isShiftPressed
            if (if (isPan) gestures.pan else gestures.rotate) {
                controller.moveCamera {
                    if (isPan) pan(delta.x / height, delta.y / height)
                    else rotate(delta.x / height, delta.y / height)
                }
                change.consume()
            }
        }

        if (pressed.isEmpty()) {
            if (!isDrag && isTappable) {
                event.changes.fastForEach { it.consume() }
                controller.tap(down.position.x / size.width, down.position.y / height)
            }
            return
        }
    }
}

private suspend fun AwaitPointerEventScope.awaitDown(): PointerEvent {
    while (true) {
        val event = awaitPointerEvent()
        if (event.changes.fastAll { it.changedToDown() }) return event
    }
}

/** Zoom factor for a wheel or trackpad event, whose units differ on every platform. */
private fun scrollZoom(delta: Float, event: PointerEvent): Float =
    exp((-delta * scrollZoomSpeed(event)).coerceIn(-0.5f, 0.5f))

internal expect fun scrollZoomSpeed(event: PointerEvent): Float
