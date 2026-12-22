package dev.catbit.composegltf.sample

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.BottomSheetScaffold
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import composegltf.sample.shared.generated.resources.Res
import dev.catbit.composegltf.CameraConfig
import dev.catbit.composegltf.ClickHighlight
import dev.catbit.composegltf.SceneConfig
import dev.catbit.composegltf.SceneLoadState
import dev.catbit.composegltf.SceneState
import dev.catbit.composegltf.SceneView
import dev.catbit.composegltf.rememberSceneState

private val sceneConfig = SceneConfig(
    backgroundColor = Color(0xFF14181D),
    camera = CameraConfig(initialTheta = 0.95f, initialPhi = 1.15f),
    clickHighlight = ClickHighlight(color = Color(red = 0.2f, green = 0.6f, blue = 1f), enableToggle = true),
)

private val colorScheme = darkColorScheme(
    primary = Color(0xFF8CC8FF),
    onPrimary = Color(0xFF00324F),
    background = Color(0xFF14181D),
    surface = Color(0xFF14181D),
    surfaceVariant = Color(0xFF2A323B),
    surfaceContainerLow = Color(0xFF1B2128),
    surfaceContainer = Color(0xFF1F262E),
    surfaceContainerHigh = Color(0xFF252D36),
    surfaceContainerHighest = Color(0xFF2B343F),
    secondaryContainer = Color(0xFF1F4A6B),
    onSecondaryContainer = Color(0xFFD3E9FF),
    outline = Color(0xFF6F7B88),
    outlineVariant = Color(0xFF3A444F),
)

/** Pick a model, then its parts, in the list or on the model itself, and paint them. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App() {
    MaterialTheme(colorScheme) {
        val scene = rememberSceneState(sceneConfig)
        var model by remember { mutableStateOf(SampleModel.SteelHall) }
        val tags = remember(model) { mutableStateMapOf<String, Tag>() }
        var attempt by remember { mutableIntStateOf(0) }

        LaunchedEffect(model, attempt) {
            scene.clipPlane = null
            scene.load(Res.readBytes(model.path))
        }
        // The tags are not a key of the effect, which would compose the whole app again for each one.
        LaunchedEffect(tags) {
            snapshotFlow { tags.toMap() }.collect { all -> scene.paintNodes(all.mapValues { it.value.color }) }
        }

        val models = @Composable { modifier: Modifier -> ModelPicker(model, onPick = { model = it }, modifier) }
        val parts = @Composable { modifier: Modifier -> PartsPanel(scene, model, tags, modifier) }
        val viewer = @Composable { modifier: Modifier -> Viewer(scene, tags, onRetry = { attempt++ }, modifier) }

        Surface(Modifier.fillMaxSize(), color = colorScheme.background) {
            BoxWithConstraints {
                if (maxWidth >= 840.dp) {
                    Row(Modifier.safeDrawingPadding().padding(16.dp), Arrangement.spacedBy(16.dp)) {
                        Column(Modifier.width(340.dp).fillMaxHeight(), Arrangement.spacedBy(12.dp)) {
                            models(Modifier.fillMaxWidth())
                            parts(Modifier.weight(1f))
                        }
                        viewer(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(24.dp)))
                    }
                } else {
                    BottomSheetScaffold(
                        sheetContent = { parts(Modifier.fillMaxWidth().height(480.dp).padding(horizontal = 16.dp)) },
                        sheetPeekHeight = 220.dp,
                    ) {
                        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(bottom = 190.dp)) {
                            models(Modifier.padding(horizontal = 16.dp).horizontalScroll(rememberScrollState()))
                            viewer(Modifier.fillMaxWidth().weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModelPicker(current: SampleModel, onPick: (SampleModel) -> Unit, modifier: Modifier) {
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SampleModel.entries.forEach { model ->
            FilterChip(selected = model == current, onClick = { onPick(model) }, label = { Text(model.title) })
        }
    }
}

@Composable
private fun Viewer(scene: SceneState, tags: Map<String, Tag>, onRetry: () -> Unit, modifier: Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        // Where on the part it was tapped.
        var mark by remember(scene.nodes) { mutableStateOf<Triple<Float, Float, Float>?>(null) }

        SceneView(
            state = scene,
            modifier = Modifier.fillMaxSize(),
            onNodeClick = { _, position -> mark = position },
            onEmptyClick = { mark = null; scene.clearSelection() },
        ) {
            if (scene.selectedNodes.isNotEmpty()) mark?.let {
                Box(Modifier.anchorToPosition(it).size(12.dp).background(Color.White, CircleShape).border(3.dp, Color.Black, CircleShape))
            }
            scene.selectedNodes.take(12).forEach { node ->
                Label(node.name, tags[node.name], Modifier.anchorToNode(node.name, Alignment.BottomCenter))
            }
        }

        when (val state = scene.loadState) {
            SceneLoadState.Idle, SceneLoadState.Loading -> CircularProgressIndicator()
            is SceneLoadState.Failed -> Column(
                Modifier.padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("The model could not be opened")
                Text(state.error.message.orEmpty(), style = MaterialTheme.typography.bodySmall)
                Button(onClick = onRetry) { Text("Try again") }
            }
            SceneLoadState.Loaded -> ViewerTools(scene, Modifier.align(Alignment.TopCenter))
        }
    }
}

@Composable
private fun Label(name: String, tag: Tag?, modifier: Modifier) {
    Text(
        text = tag?.let { "$name: ${it.label}" } ?: name,
        modifier = modifier
            .padding(bottom = 10.dp)
            .background(Color(0xE61B2026), RoundedCornerShape(8.dp))
            .border(1.dp, tag?.color ?: Color.Gray, RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        style = MaterialTheme.typography.labelSmall,
    )
}
