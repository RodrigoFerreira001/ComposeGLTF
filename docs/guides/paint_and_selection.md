# Paint and selection

Both change how a node looks, and they are independent: a painted node can be selected, and gets its paint back
afterwards.

## Paint

```kotlin
fun paint(scene: SceneState) {
    scene.paintNode("Door", Color.Red)
    scene.removePaint("Door")
    scene.resetAllPaintings()
}
```

When colors come from your own data, describe them all with `paintNodes`. It paints exactly those nodes and clears the
others:

```kotlin
enum class Status(val color: Color) { Approved(Color.Green), Rejected(Color.Red) }

@Composable
fun StatusColors(scene: SceneState, status: Map<String, Status>) {
    LaunchedEffect(status) { scene.paintNodes(status.mapValues { it.value.color }) }
}
```

Thousands of nodes are fine. Only what changed is applied, once per frame, and nodes painted alike share materials.

- **Textures are kept**, and tinted by the color. Dark ones make it look darker.
- **Groups are not painted.** See [Groups](nodes.md#groups).
- **Transparency** in the color only shows on materials that are transparent in the file. To see through a part, use
  [`NodeVisibility.Ghosted`](visibility.md).

## Select by tapping

Set `clickHighlight` in the configuration. Without it, taps only call `onNodeClick`.

```kotlin
val selectable = SceneConfig(
    clickHighlight = ClickHighlight(color = Color.Cyan, enableToggle = true),
)
```

`enableToggle` clears the selection when the selected node is tapped again. To select several nodes, turn on
`isMultiSelection`, which makes taps add and remove:

```kotlin
@Composable
fun MultiSelectSwitch(scene: SceneState) {
    Switch(checked = scene.isMultiSelection, onCheckedChange = { scene.isMultiSelection = it })
}
```

## Select by code

`selectNode` and `selectNodes` replace the selection and move the camera to it. They work without `clickHighlight` too,
with the color of `SceneConfig.selectHighlightColor`.

```kotlin
fun select(scene: SceneState) {
    scene.selectNode("Door")
    scene.selectNodes(listOf("Door", "Window"))
    scene.clearSelection()
}
```

`selectedNodes` and `selectedNode` are snapshot state, so composables that read them follow both taps and code.

## Find what is covered

`ghostUnselected` makes everything but the selection almost transparent, for as long as there is one:

```kotlin
fun xRay(scene: SceneState, name: String) {
    scene.ghostUnselected = true
    scene.selectNode(name)
}
```
