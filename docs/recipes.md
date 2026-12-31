# Recipes

## Inspection: color parts by status

Tap a part, give it a status, and see the whole model colored by it. The map is yours, and the viewer follows it.

```kotlin
enum class Result(val color: Color) { Approved(Color(0xFF43A047)), Repair(Color(0xFFFBC02D)) }

@Composable
fun Inspection(model: ByteArray) {
    val scene = rememberSceneState(SceneConfig(clickHighlight = ClickHighlight(Color.Cyan)))
    var results by remember { mutableStateOf(emptyMap<String, Result>()) }

    LaunchedEffect(model) { scene.load(model) }
    LaunchedEffect(results) { scene.paintNodes(results.mapValues { it.value.color }) }

    Column {
        SceneView(scene, Modifier.fillMaxWidth().weight(1f))
        scene.selectedNode?.let { part ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(part.name, Modifier.weight(1f))
                Result.entries.forEach { result ->
                    TextButton(onClick = { results = results + (part.name to result) }) { Text(result.name) }
                }
            }
        }
    }
}
```

## Save a picture

`captureImage` returns what the viewer displays, without the content on top, or `null` if no `SceneView` is displaying the
model.

```kotlin
@Composable
fun PictureButton(scene: SceneState, onPicture: (ByteArray) -> Unit) {
    val scope = rememberCoroutineScope()
    Button(
        onClick = {
            scope.launch {
                val image = scene.captureImage() ?: return@launch
                onPicture(withContext(Dispatchers.Default) { image.encodeToPng() })
            }
        },
    ) { Text("Picture") }
}
```

## Search for a part

```kotlin
@Composable
fun PartSearch(scene: SceneState) {
    var query by remember { mutableStateOf("") }
    val found = remember(scene.nodes, query) {
        scene.nodes.filter { it.isPart && query.isNotBlank() && it.name.contains(query, ignoreCase = true) }
    }
    Column {
        TextField(query, onValueChange = { query = it })
        found.take(10).forEach { part ->
            Text(part.name, Modifier.clickable { scene.selectNode(part.name) })
        }
    }
}
```

## Keep the model when the layout changes

Create the state above the choice of layout. The model stays loaded, with its paint and camera.

```kotlin
@Composable
fun AdaptiveViewer(model: ByteArray) {
    val scene = rememberSceneState()
    LaunchedEffect(model) { scene.load(model) }

    BoxWithConstraints {
        if (maxWidth > 840.dp) {
            Row {
                PartSearch(scene)
                SceneView(scene, Modifier.weight(1f).fillMaxHeight())
            }
        } else {
            SceneView(scene, Modifier.fillMaxSize())
        }
    }
}
```

## Show a picture of the model until it is ready

```kotlin
@Composable
fun ViewerWithPlaceholder(scene: SceneState, placeholder: @Composable () -> Unit) {
    var isRendered by remember { mutableStateOf(false) }
    Box {
        SceneView(scene, Modifier.fillMaxSize(), onModelRendered = { isRendered = true })
        if (!isRendered) placeholder()
    }
}
```
