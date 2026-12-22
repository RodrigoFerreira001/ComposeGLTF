package dev.catbit.composegltf.sample

import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedAssistChip
import androidx.compose.material3.ElevatedFilterChip
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.computedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.dp
import dev.catbit.composegltf.CameraProjection
import dev.catbit.composegltf.CameraView
import dev.catbit.composegltf.ClipPlane
import dev.catbit.composegltf.NodeVisibility
import dev.catbit.composegltf.SceneState
import kotlinx.coroutines.launch

@Composable
fun ViewerTools(scene: SceneState, modifier: Modifier = Modifier) {
    var isIsolated by remember { mutableStateOf(false) }
    var picture by remember { mutableStateOf<ImageBitmap?>(null) }
    val scope = rememberCoroutineScope()

    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            Arrangement.spacedBy(8.dp),
        ) {
            Views(scene)
            Toggle("X-ray", scene.ghostUnselected) { scene.ghostUnselected = it }
            Toggle("Isolate", isIsolated, enabled = isIsolated || scene.selectedNodes.isNotEmpty()) { isolate ->
                isIsolated = isolate
                val names = scene.selectedNodes.map { it.name }
                if (isolate) scene.isolateNodes(names, NodeVisibility.Hidden) else scene.resetVisibility()
                if (isolate) scene.focusOn(names)
            }
            Toggle("Multi-select", scene.isMultiSelection) { scene.isMultiSelection = it }
            val hasCut by remember(scene) { computedStateOf { scene.clipPlane != null } }
            Toggle("Cut", hasCut) { cut ->
                scene.clipPlane = scene.modelBounds?.takeIf { cut }?.let { ClipPlane.above((it.min.second + it.max.second) / 2) }
            }
            Toggle("Orthographic", scene.projection == CameraProjection.Orthographic) {
                scene.projection = if (it) CameraProjection.Orthographic else CameraProjection.Perspective
            }
            ElevatedAssistChip({ scope.launch { picture = scene.captureImage() } }, { Text("Picture") })
        }
        CutSlider(scene)
    }

    picture?.let {
        AlertDialog(
            onDismissRequest = { picture = null },
            confirmButton = { TextButton({ picture = null }) { Text("Close") } },
            title = { Text("Picture, ${it.width} × ${it.height}") },
            text = { Image(it, contentDescription = "Picture of the model") },
        )
    }
}

/** On its own, so that dragging it does not compose the other tools. */
@Composable
private fun CutSlider(scene: SceneState) {
    val bounds = scene.modelBounds ?: return
    val plane = scene.clipPlane ?: return
    Slider(
        value = plane.point.second,
        onValueChange = { scene.clipPlane = ClipPlane.above(it) },
        modifier = Modifier.widthIn(max = 420.dp).padding(horizontal = 24.dp),
        valueRange = bounds.min.second..bounds.max.second,
    )
}

@Composable
private fun Toggle(label: String, isOn: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) =
    ElevatedFilterChip(isOn, { onChange(!isOn) }, { Text(label) }, enabled = enabled)

@Composable
private fun Views(scene: SceneState) = Box {
    var isOpen by remember { mutableStateOf(false) }
    ElevatedAssistChip({ isOpen = true }, { Text("Views") })
    DropdownMenu(isOpen, { isOpen = false }) {
        @Composable
        fun item(label: String, action: () -> Unit) = DropdownMenuItem({ Text(label) }, { isOpen = false; action() })
        item("Initial", scene::resetCamera)
        item("Front") { scene.lookFrom(CameraView.Front) }
        item("Back") { scene.lookFrom(CameraView.Back) }
        item("Left") { scene.lookFrom(CameraView.Left) }
        item("Right") { scene.lookFrom(CameraView.Right) }
        item("Top") { scene.lookFrom(CameraView.Top) }
        item("Isometric") { scene.lookFrom(CameraView.Isometric) }
    }
}
