# Content on the model

The last parameter of `SceneView` is drawn on top of the model. It is a `Box`, so content can be aligned as usual, and it
can also follow the model.

## Follow a node

```kotlin
@Composable
fun LabeledSelection(scene: SceneState) {
    SceneView(scene, Modifier.fillMaxSize()) {
        scene.selectedNode?.let { node ->
            Text(
                text = node.name,
                modifier = Modifier
                    .anchorToNode(node.name, Alignment.BottomCenter)
                    .background(Color.White)
                    .padding(8.dp),
            )
        }
    }
}
```

`alignment` is the spot of the content that sits on the anchor: with `BottomCenter`, the label stands on the part.

## Follow a position

`onNodeClick` reports the exact position of the tap, which suits marks and notes:

```kotlin
@Composable
fun Marks(scene: SceneState) {
    val marks = remember { mutableStateListOf<Triple<Float, Float, Float>>() }
    SceneView(
        state = scene,
        modifier = Modifier.fillMaxSize(),
        onNodeClick = { _, position -> marks += position },
    ) {
        marks.forEach { mark ->
            Box(Modifier.anchorToPosition(mark).size(12.dp).background(Color.Red, CircleShape))
        }
    }
}
```

## Good to know

- Put the anchor **first** in the chain of modifiers, before sizes, backgrounds and clicks.
- Following the camera only places the content again. It is neither composed nor measured, so dozens of labels are fine.
- Content is not displayed while its anchor is behind the camera, cut by a clip plane, or on a node that is not visible.
- It **is** displayed when other parts are in front of its anchor.
- `captureImage` leaves it out.
